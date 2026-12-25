package dev.custom.witcher3nativesdlauncher;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

public final class SwitchCrypto {

    private SwitchCrypto() {}

    public static final class KeySet {
        public byte[] headerKey;
        public final Map<Integer, byte[]> keyAreaKeyApp = new HashMap<>();
        public final Map<Integer, byte[]> titleKek = new HashMap<>();
        public final Map<String, byte[]> titleKeys = new HashMap<>();
    }

    private static final String[] FALLBACK_KEY_DIRS = {
        "/storage/emulated/0/Download",
        "/storage/emulated/0/Documents",
        "/storage/emulated/0",
        "/storage/emulated/0/switch",
        "/storage/emulated/0/keys"
    };

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    public static String toHex(byte[] data, int off, int len) {
        char[] out = new char[len * 2];
        for (int i = 0; i < len; i++) {
            int v = data[off + i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }

    public static String toHex(byte[] data) {
        return toHex(data, 0, data.length);
    }

    public static byte[] fromHex(String hex) {
        String s = hex.trim();
        if ((s.length() & 1) != 0) {
            return null;
        }
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(s.charAt(i * 2), 16);
            int lo = Character.digit(s.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                return null;
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    public static boolean isAllZero(byte[] data, int off, int len) {
        for (int i = 0; i < len; i++) {
            if (data[off + i] != 0) {
                return false;
            }
        }
        return true;
    }

    public static void parseKeysFile(File file, KeySet out, boolean isTitleKeys) throws IOException {
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                int hash = line.indexOf('#');
                if (hash >= 0) {
                    line = line.substring(0, hash);
                }
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }
                int eq = line.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String k = line.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                String v = line.substring(eq + 1).trim();
                if (isTitleKeys) {
                    if (k.length() == 32 && fromHex(k) != null) {
                        byte[] tk = fromHex(v);
                        if (tk != null && tk.length == 16) {
                            out.titleKeys.put(k, tk);
                        }
                    }
                    continue;
                }
                if ("header_key".equals(k)) {
                    byte[] hk = fromHex(v);
                    if (hk != null && hk.length == 32) {
                        out.headerKey = hk;
                    }
                } else if (k.startsWith("key_area_key_application_")) {
                    String suffix = k.substring("key_area_key_application_".length());
                    Integer idx = parseHexByte(suffix);
                    byte[] key = fromHex(v);
                    if (idx != null && key != null && key.length == 16) {
                        out.keyAreaKeyApp.put(idx, key);
                    }
                } else if (k.startsWith("titlekek_")) {
                    String suffix = k.substring("titlekek_".length());
                    Integer idx = parseHexByte(suffix);
                    byte[] key = fromHex(v);
                    if (idx != null && key != null && key.length == 16) {
                        out.titleKek.put(idx, key);
                    }
                }
            }
        }
    }

    private static Integer parseHexByte(String s) {
        if (s.isEmpty() || s.length() > 2) {
            return null;
        }
        try {
            return Integer.parseInt(s, 16);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static File findKeyFile(File nspDir, String baseName) {
        String[] candidates = { baseName, baseName + ".txt" };

        if (nspDir != null && nspDir.isDirectory()) {
            File f = findInDirCaseInsensitive(nspDir, candidates);
            if (f != null) return f;

            File keysSub = new File(nspDir, "keys");
            if (keysSub.isDirectory()) {
                f = findInDirCaseInsensitive(keysSub, candidates);
                if (f != null) return f;
            }

            File switchSub = new File(nspDir, "switch");
            if (switchSub.isDirectory()) {
                f = findInDirCaseInsensitive(switchSub, candidates);
                if (f != null) return f;
            }

            File[] subs = nspDir.listFiles();
            if (subs != null) {
                Arrays.sort(subs);
                for (File sub : subs) {
                    if (sub.isDirectory()) {
                        String sn = sub.getName().toLowerCase(Locale.ROOT);
                        if ("keys".equals(sn) || "switch".equals(sn)) {
                            continue;
                        }
                        f = findInDirCaseInsensitive(sub, candidates);
                        if (f != null) return f;
                    }
                }
            }
        }

        for (String fallback : FALLBACK_KEY_DIRS) {
            File dir = new File(fallback);
            if (dir.isDirectory()) {
                File f = findInDirCaseInsensitive(dir, candidates);
                if (f != null) return f;
            }
        }
        return null;
    }

    private static File findInDirCaseInsensitive(File dir, String[] names) {
        File[] list = dir.listFiles();
        if (list == null) {
            // Try direct exact-case lookup if listing fails
            for (String n : names) {
                File direct = new File(dir, n);
                if (direct.isFile() && direct.canRead()) {
                    return direct;
                }
            }
            return null;
        }
        for (String want : names) {
            for (File f : list) {
                if (f.isFile() && f.getName().equalsIgnoreCase(want) && f.canRead()) {
                    return f;
                }
            }
        }
        return null;
    }

    public static byte[] aesEcbDecrypt(byte[] key16, byte[] data, int off, int len) throws IOException {
        try {
            Cipher c = Cipher.getInstance("AES/ECB/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key16, "AES"));
            return c.doFinal(data, off, len);
        } catch (Exception e) {
            throw new IOException("AES-ECB decrypt failed: " + e.getMessage(), e);
        }
    }

    public static byte[] aesEcbEncrypt(byte[] key16, byte[] data, int off, int len) throws IOException {
        try {
            Cipher c = Cipher.getInstance("AES/ECB/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key16, "AES"));
            return c.doFinal(data, off, len);
        } catch (Exception e) {
            throw new IOException("AES-ECB encrypt failed: " + e.getMessage(), e);
        }
    }

    public static void aesXtsDecryptSector(
            byte[] key32, byte[] src, int srcOff, byte[] dst, int dstOff, int len, long sectorIndex)
            throws IOException {
        if ((len & 0xF) != 0) {
            throw new IllegalArgumentException("XTS length must be a multiple of 16");
        }
        byte[] dataKey = Arrays.copyOfRange(key32, 0, 16);
        byte[] tweakKey = Arrays.copyOfRange(key32, 16, 32);

        byte[] tweakPlain = new byte[16];
        long s = sectorIndex;
        for (int i = 15; i >= 8; i--) {
            tweakPlain[i] = (byte) (s & 0xFF);
            s >>>= 8;
        }
        byte[] tweak = aesEcbEncrypt(tweakKey, tweakPlain, 0, 16);

        try {
            Cipher dec = Cipher.getInstance("AES/ECB/NoPadding");
            dec.init(Cipher.DECRYPT_MODE, new SecretKeySpec(dataKey, "AES"));

            byte[] blockIn = new byte[16];
            byte[] blockOut = new byte[16];
            for (int pos = 0; pos < len; pos += 16) {
                for (int i = 0; i < 16; i++) {
                    blockIn[i] = (byte) (src[srcOff + pos + i] ^ tweak[i]);
                }
                dec.doFinal(blockIn, 0, 16, blockOut, 0);
                for (int i = 0; i < 16; i++) {
                    dst[dstOff + pos + i] = (byte) (blockOut[i] ^ tweak[i]);
                }
                mulX(tweak);
            }
        } catch (Exception e) {
            throw new IOException("AES-XTS decrypt failed: " + e.getMessage(), e);
        }
    }

    public static void aesXtsEncryptSector(
            byte[] key32, byte[] src, int srcOff, byte[] dst, int dstOff, int len, long sectorIndex)
            throws IOException {
        if ((len & 0xF) != 0) {
            throw new IllegalArgumentException("XTS length must be a multiple of 16");
        }
        byte[] dataKey = Arrays.copyOfRange(key32, 0, 16);
        byte[] tweakKey = Arrays.copyOfRange(key32, 16, 32);

        byte[] tweakPlain = new byte[16];
        long s = sectorIndex;
        for (int i = 15; i >= 8; i--) {
            tweakPlain[i] = (byte) (s & 0xFF);
            s >>>= 8;
        }
        byte[] tweak = aesEcbEncrypt(tweakKey, tweakPlain, 0, 16);

        try {
            Cipher enc = Cipher.getInstance("AES/ECB/NoPadding");
            enc.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(dataKey, "AES"));

            byte[] blockIn = new byte[16];
            byte[] blockOut = new byte[16];
            for (int pos = 0; pos < len; pos += 16) {
                for (int i = 0; i < 16; i++) {
                    blockIn[i] = (byte) (src[srcOff + pos + i] ^ tweak[i]);
                }
                enc.doFinal(blockIn, 0, 16, blockOut, 0);
                for (int i = 0; i < 16; i++) {
                    dst[dstOff + pos + i] = (byte) (blockOut[i] ^ tweak[i]);
                }
                mulX(tweak);
            }
        } catch (Exception e) {
            throw new IOException("AES-XTS encrypt failed: " + e.getMessage(), e);
        }
    }

    private static void mulX(byte[] tweak) {
        int carry = (tweak[15] & 0x80) != 0 ? 1 : 0;
        for (int i = 15; i > 0; i--) {
            tweak[i] = (byte) (((tweak[i] & 0xFF) << 1) | ((tweak[i - 1] & 0x80) >>> 7));
        }
        tweak[0] = (byte) (((tweak[0] & 0xFF) << 1) ^ (carry != 0 ? 0x87 : 0));
    }

    public static byte[] decryptNcaHeader(byte[] headerKey32, byte[] raw0xC00) throws IOException {
        if (raw0xC00.length < 0xC00) {
            throw new IOException("short NCA header");
        }
        byte[] out = new byte[0xC00];
        aesXtsDecryptSector(headerKey32, raw0xC00, 0x000, out, 0x000, 0x200, 0);
        aesXtsDecryptSector(headerKey32, raw0xC00, 0x200, out, 0x200, 0x200, 1);

        boolean isNca3 = out[0x200] == 'N' && out[0x201] == 'C' && out[0x202] == 'A' && out[0x203] == '3';
        boolean isNca2 = out[0x200] == 'N' && out[0x201] == 'C' && out[0x202] == 'A' && out[0x203] == '2';
        if (!isNca3 && !isNca2) {
            throw new IOException("NCA header did not decrypt (prod.keys header_key wrong?)");
        }
        for (int s = 2; s < 6; s++) {
            long tweakIdx = isNca3 ? s : 0;
            aesXtsDecryptSector(headerKey32, raw0xC00, s * 0x200, out, s * 0x200, 0x200, tweakIdx);
        }
        return out;
    }

    public static void aesCtrCrypt(
            byte[] key16, byte[] sectionCtrLe8, long offsetInNca, byte[] buf, int off, int len)
            throws IOException {
        if (len <= 0) {
            return;
        }
        try {
            Cipher enc = Cipher.getInstance("AES/ECB/NoPadding");
            enc.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key16, "AES"));

            byte[] iv = new byte[16];
            // Upper 8 bytes = sectionCtrLe8 reversed
            for (int i = 0; i < 8; i++) {
                iv[i] = sectionCtrLe8[7 - i];
            }
            long blockIdx = offsetInNca >>> 4;
            int skip = (int) (offsetInNca & 0xF);
            byte[] keystream = new byte[16];

            int pos = 0;
            while (pos < len) {
                long b = blockIdx;
                for (int i = 15; i >= 8; i--) {
                    iv[i] = (byte) (b & 0xFF);
                    b >>>= 8;
                }
                enc.doFinal(iv, 0, 16, keystream, 0);
                int take = Math.min(16 - skip, len - pos);
                for (int i = 0; i < take; i++) {
                    buf[off + pos + i] ^= keystream[skip + i];
                }
                pos += take;
                skip = 0;
                blockIdx++;
            }
        } catch (Exception e) {
            throw new IOException("AES-CTR failed: " + e.getMessage(), e);
        }
    }
}
