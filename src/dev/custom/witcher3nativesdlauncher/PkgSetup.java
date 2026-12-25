package dev.custom.witcher3nativesdlauncher;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class PkgSetup {

    private PkgSetup() {}

    public interface ProgressListener {
        void onLog(String msg);
    }

    public static final class Result {
        public long programId;
        public boolean hasUpdate;
        public int dlcCount;
        public String exefsSource;
        public File pkgCfgFile;
        public File exefsDir;
        public int nspScanned;
        public boolean hasLosslessDll;
    }

    public static final class ConfigStatus {
        public boolean ready;
        public String summary;
        public int missingNspCount;
        public List<String> missingNspPaths = new ArrayList<>();
        public boolean hasLosslessDll;
        public String programId = "";
        public boolean hasBase;
        public boolean hasUpdate;
        public int dlcCount;
        public String readError;
    }

    private static final class Pfs0Entry {
        long offset;
        long size;
        String name;
    }

    private static final class NcaEntry {
        long titleId;
        long ncaOffsetInNsp;
        byte[] ctrKey;
        String nspPath;
        File localNspFile;
        byte[] decryptedHeader;
    }

    private static int u32Le(byte[] b, int off) {
        return (b[off] & 0xFF)
                | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16)
                | ((b[off + 3] & 0xFF) << 24);
    }

    private static long u32LeUnsigned(byte[] b, int off) {
        return u32Le(b, off) & 0xFFFFFFFFL;
    }

    private static long u64Le(byte[] b, int off) {
        long lo = u32LeUnsigned(b, off);
        long hi = u32LeUnsigned(b, off + 4);
        return lo | (hi << 32);
    }

    private static void readFullyAt(RandomAccessFile raf, long pos, byte[] dst, int off, int len)
            throws IOException {
        raf.seek(pos);
        raf.readFully(dst, off, len);
    }

    public static Result setup(
            File nspDir, File dataRootDir, String androidNspDirOverride, ProgressListener log)
            throws IOException {
        if (log == null) {
            log = msg -> {};
        }
        if (nspDir == null || !nspDir.isDirectory()) {
            throw new IOException("NSP folder does not exist: " + nspDir);
        }
        String androidNspDir = (androidNspDirOverride != null && !androidNspDirOverride.isEmpty())
                ? androidNspDirOverride
                : nspDir.getAbsolutePath();
        while (androidNspDir.length() > 1 && androidNspDir.endsWith("/")) {
            androidNspDir = androidNspDir.substring(0, androidNspDir.length() - 1);
        }

        // Load prod.keys & optional title.keys
        File prodKeysFile = SwitchCrypto.findKeyFile(nspDir, "prod.keys");
        if (prodKeysFile == null) {
            throw new IOException(
                    "No prod.keys in " + nspDir.getAbsolutePath()
                            + " (nor in its keys/switch subfolder, Download or Documents).");
        }
        log.onLog("prod.keys: " + prodKeysFile.getAbsolutePath());

        SwitchCrypto.KeySet keys = new SwitchCrypto.KeySet();
        SwitchCrypto.parseKeysFile(prodKeysFile, keys, false);
        if (keys.headerKey == null || keys.headerKey.length != 32) {
            throw new IOException("prod.keys has no valid header_key.");
        }

        File titleKeysFile = SwitchCrypto.findKeyFile(nspDir, "title.keys");
        if (titleKeysFile != null) {
            log.onLog("title.keys: " + titleKeysFile.getAbsolutePath());
            SwitchCrypto.parseKeysFile(titleKeysFile, keys, true);
        } else {
            log.onLog("title.keys: not found (will use tickets inside NSPs)");
        }

        File[] allFiles = nspDir.listFiles();
        if (allFiles == null) {
            throw new IOException("Cannot list folder: " + nspDir.getAbsolutePath());
        }
        List<File> nspFiles = new ArrayList<>();
        for (File f : allFiles) {
            if (f.isFile() && f.getName().toLowerCase(Locale.ROOT).endsWith(".nsp")) {
                nspFiles.add(f);
            }
        }
        nspFiles.sort(Comparator.comparing(f -> f.getName().toLowerCase(Locale.ROOT)));
        if (nspFiles.isEmpty()) {
            throw new IOException("No .nsp files found in " + nspDir.getAbsolutePath());
        }

        NcaEntry baseNca = null;
        NcaEntry updateNca = null;
        Map<Long, NcaEntry> aocByTitleId = new LinkedHashMap<>();
        int scanned = 0;
        String lastNcaErr = null;

        for (File nspFile : nspFiles) {
            scanned++;
            log.onLog("Scanning " + nspFile.getName() + "...");
            try (RandomAccessFile raf = new RandomAccessFile(nspFile, "r")) {
                Pfs0Result pfs0 = parsePfs0(raf, 0L, nspFile.getName());

                // Pass 1: tickets (.tik)
                for (Pfs0Entry e : pfs0.entries) {
                    if (e.name.toLowerCase(Locale.ROOT).endsWith(".tik") && e.size >= 0x200 && e.size <= 0x10000) {
                        byte[] tik = new byte[(int) e.size];
                        readFullyAt(raf, pfs0.dataBase + e.offset, tik, 0, tik.length);
                        parseTicketIntoKeys(tik, keys);
                    }
                }

                // Pass 2: NCAs (skip *.cnmt.nca)
                for (Pfs0Entry e : pfs0.entries) {
                    String lower = e.name.toLowerCase(Locale.ROOT);
                    if (!lower.endsWith(".nca") || lower.endsWith(".cnmt.nca")) {
                        continue;
                    }
                    long ncaOff = pfs0.dataBase + e.offset;
                    if (e.size < 0xC00) {
                        continue;
                    }
                    try {
                        byte[] rawHdr = new byte[0xC00];
                        readFullyAt(raf, ncaOff, rawHdr, 0, 0xC00);
                        byte[] hdr = SwitchCrypto.decryptNcaHeader(keys.headerKey, rawHdr);

                        int contentType = hdr[0x205] & 0xFF;
                        if (contentType != 0 && contentType != 5) {
                            continue;
                        }
                        int keyGen = Math.max(hdr[0x206] & 0xFF, hdr[0x220] & 0xFF);
                        int keyIdx = keyGen > 0 ? keyGen - 1 : 0;
                        int kaekIndex = hdr[0x207] & 0xFF;
                        long titleId = u64Le(hdr, 0x210);
                        byte[] ctrKey = deriveCtrKey(hdr, kaekIndex, keyIdx, keys);

                        NcaEntry nca = new NcaEntry();
                        nca.titleId = titleId;
                        nca.ncaOffsetInNsp = ncaOff;
                        nca.ctrKey = ctrKey;
                        nca.nspPath = androidNspDir + "/" + nspFile.getName();
                        nca.localNspFile = nspFile;
                        nca.decryptedHeader = hdr;

                        if (contentType == 5) {
                            if (!aocByTitleId.containsKey(titleId)) {
                                aocByTitleId.put(titleId, nca);
                                log.onLog(String.format(Locale.ROOT, "  -> DLC (AOC) %016x", titleId));
                            }
                        } else {
                            boolean isUpdate = false;
                            boolean hasRomfsOrExefs = false;
                            for (int s = 0; s < 4; s++) {
                                int startSec = u32Le(hdr, 0x240 + s * 16);
                                int endSec = u32Le(hdr, 0x244 + s * 16);
                                if (startSec == 0 && endSec == 0) {
                                    continue;
                                }
                                int fshOff = 0x400 + s * 0x200;
                                int fsType = hdr[fshOff + 0x02] & 0xFF;
                                int hashType = hdr[fshOff + 0x03] & 0xFF;
                                int cryptoType = hdr[fshOff + 0x04] & 0xFF;
                                if (cryptoType == 4) {
                                    isUpdate = true;
                                }
                                if ((fsType == 0 && hashType == 3) || (fsType == 1 && hashType == 2)) {
                                    hasRomfsOrExefs = true;
                                }
                            }
                            if (isUpdate) {
                                updateNca = nca;
                                log.onLog(String.format(Locale.ROOT, "  -> Update program %016x", titleId));
                            } else if (hasRomfsOrExefs) {
                                baseNca = nca;
                                log.onLog(String.format(Locale.ROOT, "  -> Base program %016x", titleId));
                            }
                        }
                    } catch (IOException ex) {
                        lastNcaErr = nspFile.getName() + "/" + e.name + ": " + ex.getMessage();
                        log.onLog("  ! " + lastNcaErr);
                    }
                }
            } catch (IOException ex) {
                lastNcaErr = nspFile.getName() + ": " + ex.getMessage();
                log.onLog("  ! " + lastNcaErr);
            }
        }

        if (baseNca == null) {
            throw new IOException("No base game found in " + nspDir.getAbsolutePath()
                    + " (" + scanned + " .nsp scanned)"
                    + (lastNcaErr != null ? ": " + lastNcaErr : ""));
        }

        File extractedDir = new File(dataRootDir, "extracted");
        if (!extractedDir.exists() && !extractedDir.mkdirs()) {
            throw new IOException("Cannot create folder: " + extractedDir.getAbsolutePath());
        }
        File exefsDir = new File(extractedDir, "exefs");
        if (exefsDir.exists()) {
            deleteChildren(exefsDir);
        } else if (!exefsDir.mkdirs()) {
            throw new IOException("Cannot create folder: " + exefsDir.getAbsolutePath());
        }

        NcaEntry exefsSrc = (updateNca != null) ? updateNca : baseNca;
        String exefsLabel = (updateNca != null) ? "update" : "base game";
        log.onLog("Extracting ExeFS from " + exefsLabel + "...");
        extractExefs(exefsSrc, exefsDir, log);

        File mainFile = new File(exefsDir, "main");
        if (!mainFile.isFile() || mainFile.length() < 4) {
            throw new IOException("ExeFS extraction did not produce a valid main file.");
        }
        byte[] magic = new byte[4];
        try (FileInputStream fis = new FileInputStream(mainFile)) {
            if (fis.read(magic) != 4
                    || magic[0] != 'N' || magic[1] != 'S' || magic[2] != 'O' || magic[3] != '0') {
                throw new IOException("Extracted exefs/main is not a valid NSO0 binary.");
            }
        }
        File npdmFile = new File(exefsDir, "main.npdm");
        if (npdmFile.isFile() && npdmFile.length() >= 4) {
            try (FileInputStream fis = new FileInputStream(npdmFile)) {
                if (fis.read(magic) != 4
                        || magic[0] != 'M' || magic[1] != 'E' || magic[2] != 'T' || magic[3] != 'A') {
                    throw new IOException("Extracted exefs/main.npdm is not a valid META file.");
                }
            }
        }

        // Write pkg.cfg matching runtime/pkg.c format
        File pkgCfg = new File(extractedDir, "pkg.cfg");
        StringBuilder cfg = new StringBuilder();
        cfg.append("# witcher3-native: the player's packages, read in place (runtime/pkg.c)\n");
        cfg.append(String.format(Locale.ROOT, "program_id %016x\n", baseNca.titleId));
        cfg.append("header_key ").append(SwitchCrypto.toHex(keys.headerKey)).append('\n');
        cfg.append(String.format(Locale.ROOT, "nca base %016x %d %s %s\n",
                baseNca.titleId, baseNca.ncaOffsetInNsp,
                SwitchCrypto.toHex(baseNca.ctrKey), baseNca.nspPath));
        if (updateNca != null) {
            cfg.append(String.format(Locale.ROOT, "nca update %016x %d %s %s\n",
                    updateNca.titleId, updateNca.ncaOffsetInNsp,
                    SwitchCrypto.toHex(updateNca.ctrKey), updateNca.nspPath));
        }
        for (NcaEntry aoc : aocByTitleId.values()) {
            cfg.append(String.format(Locale.ROOT, "nca aoc %016x %d %s %s\n",
                    aoc.titleId, aoc.ncaOffsetInNsp,
                    SwitchCrypto.toHex(aoc.ctrKey), aoc.nspPath));
        }

        try (FileOutputStream fos = new FileOutputStream(pkgCfg)) {
            fos.write(cfg.toString().getBytes(StandardCharsets.UTF_8));
        }

        // Copy optional Lossless.dll from NSP folder into dataRootDir/Lossless.dll
        File dstDll = new File(dataRootDir, "Lossless.dll");
        File srcDll = findLosslessDll(nspDir);
        boolean hasDll;
        if (srcDll != null) {
            if (!srcDll.getCanonicalFile().equals(dstDll.getCanonicalFile())) {
                copyFile(srcDll, dstDll);
                log.onLog(String.format(Locale.ROOT, "Copied Lossless.dll -> %s (%.2f MB)",
                        dstDll.getAbsolutePath(), srcDll.length() / (1024.0 * 1024.0)));
            } else {
                log.onLog("Lossless.dll already in place: " + dstDll.getAbsolutePath());
            }
            hasDll = true;
        } else {
            log.onLog("Lossless.dll: not found in NSP folder (optional)");
            hasDll = dstDll.isFile();
        }

        Result r = new Result();
        r.programId = baseNca.titleId;
        r.hasUpdate = (updateNca != null);
        r.dlcCount = aocByTitleId.size();
        r.exefsSource = exefsLabel;
        r.pkgCfgFile = pkgCfg;
        r.exefsDir = exefsDir;
        r.nspScanned = scanned;
        r.hasLosslessDll = hasDll;

        log.onLog(String.format(Locale.ROOT,
                "Done! Game %016x: base%s, %d DLC; exefs from %s",
                r.programId, r.hasUpdate ? " + update" : " (no update)", r.dlcCount, r.exefsSource));
        log.onLog("Wrote " + pkgCfg.getAbsolutePath());
        return r;
    }

    public static ConfigStatus inspectExistingConfig(File dataRootDir) {
        ConfigStatus st = new ConfigStatus();
        if (dataRootDir == null) {
            st.summary = "No data folder configured.";
            return st;
        }
        File extracted = new File(dataRootDir, "extracted");
        File cfg = new File(extracted, "pkg.cfg");
        File mainFile = new File(extracted, "exefs/main");
        if (!cfg.isFile() || !mainFile.isFile()) {
            st.summary = "Not set up yet.";
            return st;
        }

        boolean hasBase = false;
        boolean hasUpdate = false;
        int dlcCount = 0;
        String programId = "";

        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(cfg), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                if (line.startsWith("program_id ")) {
                    programId = line.substring("program_id ".length()).trim();
                } else if (line.startsWith("nca ")) {
                    // Format: nca <kind> <title_id> <offset> <key> <path...>
                    int p = 0;
                    for (int sp = 0; sp < 5; sp++) {
                        p = line.indexOf(' ', p);
                        if (p < 0) break;
                        p++;
                    }
                    String[] parts = line.split("\\s+", 6);
                    if (parts.length >= 2) {
                        if ("base".equals(parts[1])) hasBase = true;
                        else if ("update".equals(parts[1])) hasUpdate = true;
                        else if ("aoc".equals(parts[1])) dlcCount++;
                    }
                    if (p > 0 && p < line.length()) {
                        String nspPath = line.substring(p);
                        if (!new File(nspPath).isFile()) {
                            st.missingNspCount++;
                            if (!st.missingNspPaths.contains(nspPath)) {
                                st.missingNspPaths.add(nspPath);
                            }
                        }
                    }
                }
            }
        } catch (IOException e) {
            st.readError = e.getMessage();
            st.summary = "Cannot read pkg.cfg: " + e.getMessage();
            return st;
        }

        st.programId = programId;
        st.hasBase = hasBase;
        st.hasUpdate = hasUpdate;
        st.dlcCount = dlcCount;

        if (!hasBase) {
            st.summary = "pkg.cfg is missing base game entry.";
            return st;
        }

        st.hasLosslessDll = new File(dataRootDir, "Lossless.dll").isFile();
        st.ready = true;
        st.summary = "Ready (" + (programId.isEmpty() ? "configured" : programId)
                + ": base" + (hasUpdate ? " + update" : "") + ", " + dlcCount + " DLC"
                + (st.hasLosslessDll ? ", Lossless.dll" : "") + ")";
        if (st.missingNspCount > 0) {
            st.summary += " — WARNING: " + st.missingNspCount + " NSP path(s) currently unreachable";
        }
        return st;
    }

    private static final class Pfs0Result {
        long dataBase;
        List<Pfs0Entry> entries;
    }

    private static Pfs0Result parsePfs0(RandomAccessFile raf, long baseOff, String label)
            throws IOException {
        byte[] head = new byte[16];
        readFullyAt(raf, baseOff, head, 0, 16);
        if (head[0] != 'P' || head[1] != 'F' || head[2] != 'S' || head[3] != '0') {
            throw new IOException(label + " is not a PFS0/NSP container");
        }
        int count = u32Le(head, 4);
        int strTabSize = u32Le(head, 8);
        if (count < 0 || count > 10000 || strTabSize < 0 || strTabSize > 16 * 1024 * 1024) {
            throw new IOException(label + " has invalid PFS0 header");
        }
        byte[] table = new byte[count * 24];
        byte[] strTab = new byte[strTabSize];
        readFullyAt(raf, baseOff + 16, table, 0, table.length);
        readFullyAt(raf, baseOff + 16 + table.length, strTab, 0, strTabSize);

        Pfs0Result res = new Pfs0Result();
        res.dataBase = baseOff + 16L + table.length + strTabSize;
        res.entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int o = i * 24;
            Pfs0Entry e = new Pfs0Entry();
            e.offset = u64Le(table, o);
            e.size = u64Le(table, o + 8);
            int nameOff = u32Le(table, o + 16);
            if (nameOff < 0 || nameOff >= strTabSize) {
                e.name = "";
            } else {
                int end = nameOff;
                while (end < strTabSize && strTab[end] != 0) end++;
                e.name = new String(strTab, nameOff, end - nameOff, StandardCharsets.UTF_8);
            }
            res.entries.add(e);
        }
        return res;
    }

    private static void parseTicketIntoKeys(byte[] tik, SwitchCrypto.KeySet keys) {
        if (tik.length < 4) return;
        int sigType = u32Le(tik, 0);
        int body;
        switch (sigType) {
            case 0x00010000:
            case 0x00010003:
                body = 0x240;
                break;
            case 0x00010001:
            case 0x00010004:
                body = 0x140;
                break;
            case 0x00010002:
            case 0x00010005:
                body = 0x80;
                break;
            default:
                return;
        }
        if (tik.length < body + 0x170) return;
        // Common titlekey check at body + 0x50 (0 == common)
        if ((tik[body + 0x50] & 0xFF) != 0) return;
        byte[] titleKey = Arrays.copyOfRange(tik, body + 0x40, body + 0x50);
        String rightsId = SwitchCrypto.toHex(tik, body + 0x160, 16);
        keys.titleKeys.put(rightsId, titleKey);
    }

    private static byte[] deriveCtrKey(byte[] hdr, int kaekIndex, int keyIdx, SwitchCrypto.KeySet keys)
            throws IOException {
        if (!SwitchCrypto.isAllZero(hdr, 0x230, 16)) {
            String rightsId = SwitchCrypto.toHex(hdr, 0x230, 16);
            byte[] encTitleKey = keys.titleKeys.get(rightsId);
            if (encTitleKey == null) {
                throw new IOException("no ticket or title.keys entry for rights id " + rightsId);
            }
            byte[] tkek = keys.titleKek.get(keyIdx);
            if (tkek == null) {
                throw new IOException(String.format(Locale.ROOT,
                        "prod.keys has no titlekek_%02x (keys older than this game's firmware?)", keyIdx));
            }
            return SwitchCrypto.aesEcbDecrypt(tkek, encTitleKey, 0, 16);
        }
        if (kaekIndex != 0) {
            throw new IOException("NCA uses a non-application key area (index " + kaekIndex + ")");
        }
        byte[] kaek = keys.keyAreaKeyApp.get(keyIdx);
        if (kaek == null) {
            throw new IOException(String.format(Locale.ROOT,
                    "prod.keys has no key_area_key_application_%02x (keys older than this game's firmware?)",
                    keyIdx));
        }
        byte[] decryptedArea = SwitchCrypto.aesEcbDecrypt(kaek, hdr, 0x300, 0x40);
        return Arrays.copyOfRange(decryptedArea, 0x20, 0x30);
    }

    private static void extractExefs(NcaEntry nca, File exefsDir, ProgressListener log)
            throws IOException {
        byte[] hdr = nca.decryptedHeader;
        int chosen = -1;
        for (int s = 0; s < 4; s++) {
            int startSec = u32Le(hdr, 0x240 + s * 16);
            int endSec = u32Le(hdr, 0x244 + s * 16);
            if (startSec == 0 && endSec == 0) continue;
            int fshOff = 0x400 + s * 0x200;
            int fsType = hdr[fshOff + 0x02] & 0xFF;
            int hashType = hdr[fshOff + 0x03] & 0xFF;
            if (fsType == 1 && hashType == 2) {
                chosen = s;
                break;
            }
        }
        if (chosen < 0) {
            throw new IOException("Program NCA has no ExeFS section.");
        }

        long secOff = u32LeUnsigned(hdr, 0x240 + chosen * 16) * 0x200L;
        int fshOff = 0x400 + chosen * 0x200;
        int cryptoType = hdr[fshOff + 0x04] & 0xFF;
        long pfs0Rel = u64Le(hdr, fshOff + 0x40);
        long pfs0OffInNca = secOff + pfs0Rel;
        byte[] secCtr = Arrays.copyOfRange(hdr, fshOff + 0x140, fshOff + 0x148);

        if (cryptoType != 1 && cryptoType != 3) {
            throw new IOException("Unsupported ExeFS crypto type: " + cryptoType);
        }

        try (RandomAccessFile raf = new RandomAccessFile(nca.localNspFile, "r")) {
            byte[] pfsHead = readNcaBytes(raf, nca.ncaOffsetInNsp, pfs0OffInNca, 16,
                    nca.ctrKey, secCtr, cryptoType);
            if (pfsHead[0] != 'P' || pfsHead[1] != 'F' || pfsHead[2] != 'S' || pfsHead[3] != '0') {
                throw new IOException("ExeFS PFS0 did not decrypt (wrong key?)");
            }
            int count = u32Le(pfsHead, 4);
            int strTabSize = u32Le(pfsHead, 8);
            if (count <= 0 || count > 1000 || strTabSize < 0 || strTabSize > 1024 * 1024) {
                throw new IOException("ExeFS PFS0 has invalid header.");
            }
            byte[] table = readNcaBytes(raf, nca.ncaOffsetInNsp, pfs0OffInNca + 16, count * 24,
                    nca.ctrKey, secCtr, cryptoType);
            byte[] strTab = readNcaBytes(raf, nca.ncaOffsetInNsp, pfs0OffInNca + 16 + count * 24L,
                    strTabSize, nca.ctrKey, secCtr, cryptoType);
            long dataBase = pfs0OffInNca + 16L + count * 24L + strTabSize;

            byte[] ioBuf = new byte[256 * 1024];
            for (int i = 0; i < count; i++) {
                int o = i * 24;
                long eOff = u64Le(table, o);
                long eSize = u64Le(table, o + 8);
                int nameOff = u32Le(table, o + 16);
                int end = nameOff;
                while (end < strTabSize && strTab[end] != 0) end++;
                String name = new String(strTab, nameOff, end - nameOff, StandardCharsets.UTF_8);
                if (name.isEmpty() || name.contains("/") || name.contains("\\") || name.equals("..")) {
                    continue;
                }
                File outFile = new File(exefsDir, name);
                long remaining = eSize;
                long curOff = dataBase + eOff;
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    while (remaining > 0) {
                        int chunk = (int) Math.min(remaining, ioBuf.length);
                        readFullyAt(raf, nca.ncaOffsetInNsp + curOff, ioBuf, 0, chunk);
                        if (cryptoType == 3) {
                            SwitchCrypto.aesCtrCrypt(nca.ctrKey, secCtr, curOff, ioBuf, 0, chunk);
                        }
                        fos.write(ioBuf, 0, chunk);
                        curOff += chunk;
                        remaining -= chunk;
                    }
                }
                log.onLog(String.format(Locale.ROOT, "  exefs/%s (%.2f MB)",
                        name, eSize / (1024.0 * 1024.0)));
            }
        }
    }

    private static byte[] readNcaBytes(
            RandomAccessFile raf, long ncaOffInNsp, long offInNca, int len,
            byte[] ctrKey, byte[] secCtr, int cryptoType) throws IOException {
        byte[] buf = new byte[len];
        readFullyAt(raf, ncaOffInNsp + offInNca, buf, 0, len);
        if (cryptoType == 3) {
            SwitchCrypto.aesCtrCrypt(ctrKey, secCtr, offInNca, buf, 0, len);
        }
        return buf;
    }

    private static File findLosslessDll(File nspDir) {
        if (nspDir == null || !nspDir.isDirectory()) {
            return null;
        }
        File[] list = nspDir.listFiles();
        if (list == null) {
            return null;
        }
        File losslessSub = null;
        for (File f : list) {
            if (f.isFile() && f.getName().equalsIgnoreCase("Lossless.dll") && f.canRead()) {
                return f;
            }
            if (f.isDirectory() && f.getName().equalsIgnoreCase("Lossless")) {
                losslessSub = f;
            }
        }
        if (losslessSub != null) {
            File[] subList = losslessSub.listFiles();
            if (subList != null) {
                for (File f : subList) {
                    if (f.isFile() && f.getName().equalsIgnoreCase("Lossless.dll") && f.canRead()) {
                        return f;
                    }
                }
            }
        }
        return null;
    }

    private static void copyFile(File src, File dst) throws IOException {
        byte[] buf = new byte[256 * 1024];
        try (FileInputStream fis = new FileInputStream(src);
             FileOutputStream fos = new FileOutputStream(dst)) {
            int n;
            while ((n = fis.read(buf)) >= 0) {
                if (n > 0) {
                    fos.write(buf, 0, n);
                }
            }
        }
    }

    private static void deleteChildren(File dir) {
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) {
                deleteChildren(f);
            }
            f.delete();
        }
    }
}
