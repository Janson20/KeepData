package com.keepdata.app;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;

/** 文件摘要，用来确认备份没传坏、也没下坏。 */
public final class Hash {

    private Hash() {
    }

    public static String sha256(File file) {
        if (file == null || !file.isFile()) {
            return null;
        }
        try (InputStream in = new FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[64 * 1024];
            int len;
            while ((len = in.read(buffer)) != -1) {
                digest.update(buffer, 0, len);
            }
            return hex(digest.digest());
        } catch (Throwable t) {
            return null;
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    /**
     * 对得上返回 null，对不上返回原因。
     * size 或 sha256 缺失（老索引）时跳过对应检查，只校验有的部分。
     */
    public static String check(File file, long size, String sha256) {
        if (file == null || !file.isFile()) {
            return "文件不存在";
        }
        if (size > 0 && file.length() != size) {
            return "大小不符（应为 " + size + " 字节，实际 " + file.length() + "）";
        }
        if (sha256 != null && !sha256.isEmpty()) {
            String actual = sha256(file);
            if (actual == null) {
                return "读取文件失败";
            }
            if (!sha256.equalsIgnoreCase(actual)) {
                return "校验值不符，文件可能已损坏";
            }
        }
        return null;
    }
}
