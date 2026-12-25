import dev.custom.witcher3nativesdlauncher.PkgSetup;
import dev.custom.witcher3nativesdlauncher.StoragePathResolver;
import dev.custom.witcher3nativesdlauncher.SwitchCrypto;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class PkgSetupTest {

    private static final byte[] HEADER_KEY = hex("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f");
    private static final byte[] KAEK_APP_00 = hex("11111111111111112222222222222222");
    private static final byte[] TITLEKEK_00 = hex("33333333333333334444444444444444");

    private static final byte[] BASE_CTR_KEY = hex("a1a2a3a4a5a6a7a8a9aaabacadaeafb0");
    private static final byte[] UPD_CTR_KEY = hex("b1b2b3b4b5b6b7b8b9babbbcbdbebfc0");
    private static final byte[] DLC_CTR_KEY = hex("c1c2c3c4c5c6c7c8c9cacbcccdcecfd0");
    private static final byte[] DLC_RIGHTS_ID = hex("01003d100e9c70010000000000000000");

    private static final long BASE_TID = 0x01003d100e9c6000L;
    private static final long UPD_TID = 0x01003d100e9c6800L;
    private static final long DLC_TID = 0x01003d100e9c7001L;

    public static void main(String[] args) throws Exception {
        testStoragePathResolver();
        testPkgSetupEndToEnd();
        System.out.println("ALL TESTS PASSED");
    }

    private static void testStoragePathResolver() {
        assertEq("/storage/emulated/0", StoragePathResolver.resolveTreeDocId("primary:"), "primary root");
        assertEq("/storage/emulated/0/Games/W3", StoragePathResolver.resolveTreeDocId("primary:Games/W3"), "primary sub");
        assertEq("/storage/emulated/0/Documents/W3", StoragePathResolver.resolveTreeDocId("home:W3"), "home sub");
        assertEq("/storage/ABCD-1234/My Games/Witcher 3",
                StoragePathResolver.resolveTreeDocId("ABCD-1234:My Games/Witcher 3"), "sd sub");
        assertEq("/custom/path", StoragePathResolver.resolveTreeDocId("raw:/custom/path"), "raw");

        assertEq("/storage/ABCD-1234/W3Data",
                StoragePathResolver.defaultDataRootForNspPath("/storage/ABCD-1234/My Games/Witcher 3"),
                "default sd data root");
        assertEq("/storage/emulated/0/W3Data",
                StoragePathResolver.defaultDataRootForNspPath("/storage/emulated/0/Witcher3"),
                "default primary data root");

        assertTrue(StoragePathResolver.isValidDataRootPath("/storage/ABCD-1234/W3Data"), "valid path");
        assertTrue(!StoragePathResolver.isValidDataRootPath("/storage/ABCD-1234/My Data"), "space invalid");
        assertTrue(!StoragePathResolver.isValidDataRootPath("/storage/ABCD-1234/W3,Data"), "comma invalid");
        assertTrue(!StoragePathResolver.isValidDataRootPath("relative/path"), "relative invalid");
        System.out.println("StoragePathResolver tests: OK");
    }

    private static void testPkgSetupEndToEnd() throws Exception {
        Path tmp = Files.createTempDirectory("w3pkgtest_");
        File nspDir = tmp.resolve("nsps").toFile();
        File dataRoot = tmp.resolve("W3Data").toFile();
        nspDir.mkdirs();

        // Write prod.keys
        String prodKeys = "# test keys\n"
                + "header_key = " + SwitchCrypto.toHex(HEADER_KEY) + "\n"
                + "key_area_key_application_00 = " + SwitchCrypto.toHex(KAEK_APP_00) + "\n"
                + "titlekek_00 = " + SwitchCrypto.toHex(TITLEKEK_00) + "\n";
        writeFile(new File(nspDir, "prod.keys"), prodKeys.getBytes(StandardCharsets.UTF_8));

        // Synthetic ExeFS files
        byte[] baseMain = "NSO0_BASE_MAIN_BINARY_PAYLOAD_1234567890".getBytes(StandardCharsets.UTF_8);
        byte[] baseNpdm = "META_BASE_NPDM".getBytes(StandardCharsets.UTF_8);
        byte[] updMain = "NSO0_UPDATE_404B_MAIN_PAYLOAD_ABCDEFGHIJKLMNOP".getBytes(StandardCharsets.UTF_8);
        byte[] updNpdm = "META_UPDATE_NPDM_404B".getBytes(StandardCharsets.UTF_8);

        // Build base.nsp (key area crypto, ExeFS section + RomFS section)
        byte[] baseNca = buildProgramNca(BASE_TID, BASE_CTR_KEY, false, baseMain, baseNpdm);
        Map<String, byte[]> baseFiles = new LinkedHashMap<>();
        baseFiles.put("baseprog.nca", baseNca);
        baseFiles.put("meta.cnmt.nca", new byte[0x100]); // skipped
        long baseNcaOffset = computePfs0DataBase(baseFiles);
        writeFile(new File(nspDir, "01_base.nsp"), buildPfs0(baseFiles));

        // Build update.nsp (key area crypto, BKTR RomFS section + ExeFS section)
        byte[] updNca = buildProgramNca(UPD_TID, UPD_CTR_KEY, true, updMain, updNpdm);
        Map<String, byte[]> updFiles = new LinkedHashMap<>();
        updFiles.put("updprog.nca", updNca);
        long updNcaOffset = computePfs0DataBase(updFiles);
        writeFile(new File(nspDir, "02_update.nsp"), buildPfs0(updFiles));

        // Build dlc.nsp (ticket + titlekek crypto, PublicData contentType=5)
        byte[] encTitleKey = SwitchCrypto.aesEcbEncrypt(TITLEKEK_00, DLC_CTR_KEY, 0, 16);
        byte[] tik = buildTicket(DLC_RIGHTS_ID, encTitleKey);
        byte[] dlcNca = buildDlcNca(DLC_TID, DLC_RIGHTS_ID);
        Map<String, byte[]> dlcFiles = new LinkedHashMap<>();
        dlcFiles.put("dlc.tik", tik);
        dlcFiles.put("dlc.nca", dlcNca);
        long dlcNcaOffset = computePfs0DataBase(dlcFiles) + tik.length;
        writeFile(new File(nspDir, "03_dlc.nsp"), buildPfs0(dlcFiles));

        // Synthetic optional lowercase lossless.dll in NSP folder
        byte[] fakeDll = "MZ_SYNTHETIC_LOSSLESS_DLL_TEST_DATA".getBytes(StandardCharsets.UTF_8);
        writeFile(new File(nspDir, "lossless.dll"), fakeDll);

        String androidOverride = "/storage/ABCD-1234/My Games/Witcher 3";
        PkgSetup.Result res = PkgSetup.setup(nspDir, dataRoot, androidOverride, System.out::println);

        assertEq(Long.toHexString(BASE_TID), Long.toHexString(res.programId), "programId");
        assertTrue(res.hasUpdate, "hasUpdate");
        assertEq("1", Integer.toString(res.dlcCount), "dlcCount");
        assertEq("update", res.exefsSource, "exefsSource");

        // Verify extracted ExeFS matches UPDATE byte-for-byte
        byte[] gotMain = Files.readAllBytes(new File(dataRoot, "extracted/exefs/main").toPath());
        byte[] gotNpdm = Files.readAllBytes(new File(dataRoot, "extracted/exefs/main.npdm").toPath());
        assertTrue(Arrays.equals(updMain, gotMain), "exefs/main bytes match update");
        assertTrue(Arrays.equals(updNpdm, gotNpdm), "exefs/main.npdm bytes match update");

        // Verify pkg.cfg exact format
        List<String> lines = Files.readAllLines(res.pkgCfgFile.toPath(), StandardCharsets.UTF_8);
        assertEq("# witcher3-native: the player's packages, read in place (runtime/pkg.c)", lines.get(0), "line 0");
        assertEq(String.format(Locale.ROOT, "program_id %016x", BASE_TID), lines.get(1), "line 1");
        assertEq("header_key " + SwitchCrypto.toHex(HEADER_KEY), lines.get(2), "line 2");
        assertEq(String.format(Locale.ROOT, "nca base %016x %d %s %s/01_base.nsp",
                BASE_TID, baseNcaOffset, SwitchCrypto.toHex(BASE_CTR_KEY), androidOverride),
                lines.get(3), "line 3");
        assertEq(String.format(Locale.ROOT, "nca update %016x %d %s %s/02_update.nsp",
                UPD_TID, updNcaOffset, SwitchCrypto.toHex(UPD_CTR_KEY), androidOverride),
                lines.get(4), "line 4");
        assertEq(String.format(Locale.ROOT, "nca aoc %016x %d %s %s/03_dlc.nsp",
                DLC_TID, dlcNcaOffset, SwitchCrypto.toHex(DLC_CTR_KEY), androidOverride),
                lines.get(5), "line 5");

        // Verify optional Lossless.dll was copied to dataRoot/Lossless.dll with exact capital L
        assertTrue(res.hasLosslessDll, "res.hasLosslessDll");
        File copiedDll = new File(dataRoot, "Lossless.dll");
        assertTrue(copiedDll.isFile(), "dataRoot/Lossless.dll exists");
        assertTrue(Arrays.equals(fakeDll, Files.readAllBytes(copiedDll.toPath())), "Lossless.dll bytes match");

        // Verify inspectExistingConfig detects unreachable override paths and Lossless.dll
        PkgSetup.ConfigStatus cs = PkgSetup.inspectExistingConfig(dataRoot);
        assertTrue(cs.ready, "config ready");
        assertTrue(cs.hasLosslessDll, "cs.hasLosslessDll");
        assertTrue(cs.summary.contains("Lossless.dll"), "summary mentions Lossless.dll");
        assertEq("3", Integer.toString(cs.missingNspCount), "missing override paths flagged");

        deleteRec(tmp.toFile());
        System.out.println("PkgSetup end-to-end tests: OK");
    }

    private static byte[] buildProgramNca(
            long titleId, byte[] ctrKey, boolean isUpdate, byte[] mainBytes, byte[] npdmBytes)
            throws IOException {
        Map<String, byte[]> exefsFiles = new LinkedHashMap<>();
        exefsFiles.put("main", mainBytes);
        exefsFiles.put("main.npdm", npdmBytes);
        byte[] exefsPfs0 = buildPfs0(exefsFiles);

        int exefsSecOff = 0xC00;
        int exefsPfs0Rel = 0x200; // hash table sits before PFS0
        int exefsSecSize = alignUp(exefsPfs0Rel + exefsPfs0.length, 0x200);
        int romfsSecOff = exefsSecOff + exefsSecSize;
        int romfsSecSize = 0x200;
        int totalSize = romfsSecOff + romfsSecSize;

        byte[] nca = new byte[totalSize];
        byte[] hdr = new byte[0xC00];
        hdr[0x200] = 'N'; hdr[0x201] = 'C'; hdr[0x202] = 'A'; hdr[0x203] = '3';
        hdr[0x205] = 0; // contentType = Program
        hdr[0x206] = 0; // keyGenOld
        hdr[0x207] = 0; // kaekIndex = Application
        putU64Le(hdr, 0x210, titleId);
        hdr[0x220] = 0; // keyGen

        // Section 0: ExeFS (PFS0, HierarchicalSha256, AES-CTR)
        putU32Le(hdr, 0x240, exefsSecOff / 0x200);
        putU32Le(hdr, 0x244, (exefsSecOff + exefsSecSize) / 0x200);
        int fsh0 = 0x400;
        hdr[fsh0 + 0x02] = 1; // fsType = PFS0
        hdr[fsh0 + 0x03] = 2; // hashType = HierarchicalSha256
        hdr[fsh0 + 0x04] = 3; // cryptoType = AES-CTR
        putU64Le(hdr, fsh0 + 0x40, exefsPfs0Rel);
        putU64Le(hdr, fsh0 + 0x48, exefsPfs0.length);
        byte[] secCtr = hex("0102030405060708");
        System.arraycopy(secCtr, 0, hdr, fsh0 + 0x140, 8);

        // Section 1: RomFS (cryptoType 4 for update BKTR, 3 for base)
        putU32Le(hdr, 0x250, romfsSecOff / 0x200);
        putU32Le(hdr, 0x254, (romfsSecOff + romfsSecSize) / 0x200);
        int fsh1 = 0x600;
        hdr[fsh1 + 0x02] = 0; // fsType = RomFS
        hdr[fsh1 + 0x03] = 3; // hashType = HierarchicalIntegrity
        hdr[fsh1 + 0x04] = (byte) (isUpdate ? 4 : 3);

        // Encrypt key area with KAEK_APP_00 (CTR key sits at +0x20)
        byte[] keyArea = new byte[0x40];
        System.arraycopy(ctrKey, 0, keyArea, 0x20, 16);
        byte[] encKeyArea = SwitchCrypto.aesEcbEncrypt(KAEK_APP_00, keyArea, 0, 0x40);
        System.arraycopy(encKeyArea, 0, hdr, 0x300, 0x40);

        // Encrypt NCA3 header sectors 0..5 with HEADER_KEY
        for (int s = 0; s < 6; s++) {
            SwitchCrypto.aesXtsEncryptSector(HEADER_KEY, hdr, s * 0x200, nca, s * 0x200, 0x200, s);
        }

        // Write & encrypt ExeFS PFS0
        System.arraycopy(exefsPfs0, 0, nca, exefsSecOff + exefsPfs0Rel, exefsPfs0.length);
        SwitchCrypto.aesCtrCrypt(ctrKey, secCtr, exefsSecOff + exefsPfs0Rel, nca,
                exefsSecOff + exefsPfs0Rel, exefsPfs0.length);

        return nca;
    }

    private static byte[] buildDlcNca(long titleId, byte[] rightsId) throws IOException {
        byte[] nca = new byte[0xE00];
        byte[] hdr = new byte[0xC00];
        hdr[0x200] = 'N'; hdr[0x201] = 'C'; hdr[0x202] = 'A'; hdr[0x203] = '3';
        hdr[0x205] = 5; // contentType = PublicData (AOC/DLC)
        putU64Le(hdr, 0x210, titleId);
        System.arraycopy(rightsId, 0, hdr, 0x230, 16);

        putU32Le(hdr, 0x240, 0xC00 / 0x200);
        putU32Le(hdr, 0x244, 0xE00 / 0x200);
        int fsh0 = 0x400;
        hdr[fsh0 + 0x02] = 0; // RomFS
        hdr[fsh0 + 0x03] = 3;
        hdr[fsh0 + 0x04] = 3;

        for (int s = 0; s < 6; s++) {
            SwitchCrypto.aesXtsEncryptSector(HEADER_KEY, hdr, s * 0x200, nca, s * 0x200, 0x200, s);
        }
        return nca;
    }

    private static byte[] buildTicket(byte[] rightsId, byte[] encTitleKey) {
        byte[] tik = new byte[0x140 + 0x180];
        putU32Le(tik, 0, 0x00010004); // RSA-2048 SHA256 -> body at 0x140
        System.arraycopy(encTitleKey, 0, tik, 0x140 + 0x40, 16);
        tik[0x140 + 0x50] = 0; // common titlekey
        System.arraycopy(rightsId, 0, tik, 0x140 + 0x160, 16);
        return tik;
    }

    private static long computePfs0DataBase(Map<String, byte[]> files) {
        int strLen = 0;
        for (String name : files.keySet()) {
            strLen += name.getBytes(StandardCharsets.UTF_8).length + 1;
        }
        return 16L + files.size() * 24L + strLen;
    }

    private static byte[] buildPfs0(Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream strTab = new ByteArrayOutputStream();
        ByteArrayOutputStream entryTab = new ByteArrayOutputStream();
        ByteArrayOutputStream data = new ByteArrayOutputStream();

        long off = 0;
        for (Map.Entry<String, byte[]> e : files.entrySet()) {
            byte[] nameBytes = e.getKey().getBytes(StandardCharsets.UTF_8);
            int nameOff = strTab.size();
            strTab.write(nameBytes);
            strTab.write(0);

            byte[] content = e.getValue();
            byte[] row = new byte[24];
            putU64Le(row, 0, off);
            putU64Le(row, 8, content.length);
            putU32Le(row, 16, nameOff);
            entryTab.write(row);

            data.write(content);
            off += content.length;
        }

        byte[] head = new byte[16];
        head[0] = 'P'; head[1] = 'F'; head[2] = 'S'; head[3] = '0';
        putU32Le(head, 4, files.size());
        putU32Le(head, 8, strTab.size());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(head);
        out.write(entryTab.toByteArray());
        out.write(strTab.toByteArray());
        out.write(data.toByteArray());
        return out.toByteArray();
    }

    private static int alignUp(int v, int align) {
        return (v + align - 1) & ~(align - 1);
    }

    private static void putU32Le(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xFF);
        b[off + 1] = (byte) ((v >>> 8) & 0xFF);
        b[off + 2] = (byte) ((v >>> 16) & 0xFF);
        b[off + 3] = (byte) ((v >>> 24) & 0xFF);
    }

    private static void putU64Le(byte[] b, int off, long v) {
        putU32Le(b, off, (int) (v & 0xFFFFFFFFL));
        putU32Le(b, off + 4, (int) (v >>> 32));
    }

    private static byte[] hex(String s) {
        byte[] b = SwitchCrypto.fromHex(s);
        if (b == null) throw new IllegalArgumentException("bad hex: " + s);
        return b;
    }

    private static void writeFile(File f, byte[] data) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(data);
        }
    }

    private static void deleteRec(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) deleteRec(k);
            }
        }
        f.delete();
    }

    private static void assertEq(String expected, String actual, String label) {
        if (!expected.equals(actual)) {
            throw new AssertionError(label + ": expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private static void assertTrue(boolean cond, String label) {
        if (!cond) {
            throw new AssertionError("Assertion failed: " + label);
        }
    }
}
