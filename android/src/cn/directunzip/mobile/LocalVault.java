package cn.directunzip.mobile;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.security.*;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class LocalVault {
    private final MessageDigest hash;
    LocalVault() throws GeneralSecurityException { hash = MessageDigest.getInstance("SHA-256"); }

    void add(FileChannel input, ArchiveEngine.Cancellation cancel) throws IOException {
        long size = input.size(), offset = 0;
        hash.update(ByteBuffer.allocate(8).putLong(size).array());
        ByteBuffer buffer = ByteBuffer.allocate(256 * 1024);
        while (offset < size) {
            cancel.check();
            buffer.clear();
            int n = input.read(buffer, offset);
            if (n <= 0 || n > size - offset) throw new IOException("计算文件标识时内容发生变化。");
            hash.update(buffer.array(),0,n);
            offset += n;
        }
    }
    String finish() {
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(hash.digest());
    }

    static String protect(SecretKey key, String id, String password) throws GeneralSecurityException {
        if (password.isEmpty()) throw new GeneralSecurityException("请先填写解压码。");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        cipher.updateAAD(id.getBytes(StandardCharsets.US_ASCII));
        byte[] plain = password.getBytes(StandardCharsets.UTF_8);
        try {
            byte[] data = cipher.doFinal(plain);
            if (cipher.getIV().length != 12) throw new GeneralSecurityException("设备不支持所需的加密参数。");
            return java.util.Base64.getEncoder().encodeToString(ByteBuffer.allocate(12 + data.length)
                    .put(cipher.getIV()).put(data).array());
        } finally { java.util.Arrays.fill(plain,(byte)0); }
    }

    static String read(SecretKey key, String id, String saved) throws GeneralSecurityException {
        byte[] record = java.util.Base64.getDecoder().decode(saved);
        if (record.length < 29) throw new GeneralSecurityException("本地记录损坏。");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128, record,0,12));
        cipher.updateAAD(id.getBytes(StandardCharsets.US_ASCII));
        byte[] plain = cipher.doFinal(record,12,record.length-12);
        try { return new String(plain,StandardCharsets.UTF_8); }
        finally { java.util.Arrays.fill(plain,(byte)0); }
    }
}
