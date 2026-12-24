package com.otogarment.otomail;

import android.util.Base64;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** NTLMv2 (SPA) authentication, ported from oto-mailbox-apk server/ntlm.ts. */
final class Ntlm {
    private static final byte[] SIGNATURE = "NTLMSSP\0".getBytes(StandardCharsets.US_ASCII);
    private static final int FLAG_UNICODE = 0x00000001;
    private static final int FLAG_REQUEST_TARGET = 0x00000004;
    private static final int FLAG_NTLM = 0x00000200;
    private static final int FLAG_ALWAYS_SIGN = 0x00008000;
    private static final int FLAG_EXTENDED = 0x00080000;
    private static final int FLAG_TARGET_INFO = 0x00800000;
    private static final int TYPE1_FLAGS =
            FLAG_UNICODE | FLAG_REQUEST_TARGET | FLAG_NTLM | FLAG_ALWAYS_SIGN | FLAG_EXTENDED;

    static String type1Base64() {
        ByteBuffer buf = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN);
        buf.put(SIGNATURE);
        buf.putInt(1);
        buf.putInt(TYPE1_FLAGS);
        return Base64.encodeToString(buf.array(), Base64.NO_WRAP);
    }

    static String type3Base64(String type2Base64, String rawUsername, String password) throws Exception {
        byte[] buf = Base64.decode(type2Base64.trim(), Base64.DEFAULT);
        if (buf.length < 32) throw new Exception("NTLM Type 2 挑戰格式無效");
        ByteBuffer le = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
        if (le.getInt(8) != 2) throw new Exception("預期的 NTLM Type 2 訊息格式不符");
        int targetLen = le.getShort(12) & 0xffff;
        int targetOffset = le.getInt(16);
        int flags = le.getInt(20);
        byte[] serverChallenge = new byte[8];
        System.arraycopy(buf, 24, serverChallenge, 0, 8);
        String targetName = "";
        if (targetLen > 0 && targetOffset + targetLen <= buf.length) {
            targetName = new String(buf, targetOffset, targetLen,
                    (flags & FLAG_UNICODE) != 0 ? StandardCharsets.UTF_16LE : StandardCharsets.ISO_8859_1);
        }
        byte[] targetInfo = new byte[0];
        if ((flags & FLAG_TARGET_INFO) != 0 && buf.length >= 48) {
            int tiLen = le.getShort(40) & 0xffff;
            int tiOffset = le.getInt(44);
            if (tiLen > 0 && tiOffset + tiLen <= buf.length) {
                targetInfo = new byte[tiLen];
                System.arraycopy(buf, tiOffset, targetInfo, 0, tiLen);
            }
        }
        byte[] serverTimestamp = extractTimestamp(targetInfo);

        String username = rawUsername.trim();
        String domain = "";
        if (username.contains("\\")) {
            int i = username.indexOf('\\');
            domain = username.substring(0, i);
            username = username.substring(i + 1);
        } else if (!username.contains("@")) {
            domain = targetName;
        }

        byte[] ntHash = md4(password.getBytes(StandardCharsets.UTF_16LE));
        byte[] responseKey = hmacMd5(ntHash,
                (username.toUpperCase() + domain).getBytes(StandardCharsets.UTF_16LE));
        byte[] clientChallenge = new byte[8];
        new SecureRandom().nextBytes(clientChallenge);

        byte[] timestamp = new byte[8];
        if (serverTimestamp != null) {
            System.arraycopy(serverTimestamp, 0, timestamp, 0, 8);
        } else {
            long fileTime = (System.currentTimeMillis() + 11644473600000L) * 10000L;
            ByteBuffer.wrap(timestamp).order(ByteOrder.LITTLE_ENDIAN).putLong(fileTime);
        }
        byte[] avPairs = targetInfo.length > 0 ? targetInfo : new byte[]{0, 0, 0, 0};
        ByteBuffer temp = ByteBuffer.allocate(28 + avPairs.length + 4).order(ByteOrder.LITTLE_ENDIAN);
        temp.put((byte) 1);
        temp.put((byte) 1);
        temp.position(8);
        temp.put(timestamp);
        temp.put(clientChallenge);
        temp.position(28);
        temp.put(avPairs);

        byte[] ntProof = hmacMd5(responseKey, concat(serverChallenge, temp.array()));
        byte[] ntResponse = concat(ntProof, temp.array());
        byte[] lmProof = hmacMd5(responseKey, concat(serverChallenge, clientChallenge));
        byte[] lmResponse = concat(lmProof, clientChallenge);

        byte[] domainBuf = domain.getBytes(StandardCharsets.UTF_16LE);
        byte[] userBuf = username.getBytes(StandardCharsets.UTF_16LE);
        byte[] wsBuf = "OTOMAIL".getBytes(StandardCharsets.UTF_16LE);
        int headerLen = 64;
        int domainOff = headerLen;
        int userOff = domainOff + domainBuf.length;
        int wsOff = userOff + userBuf.length;
        int lmOff = wsOff + wsBuf.length;
        int ntOff = lmOff + lmResponse.length;
        int total = ntOff + ntResponse.length;

        ByteBuffer msg = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        msg.put(SIGNATURE);
        msg.putInt(3);
        putSecBuf(msg, 12, lmResponse.length, lmOff);
        putSecBuf(msg, 20, ntResponse.length, ntOff);
        putSecBuf(msg, 28, domainBuf.length, domainOff);
        putSecBuf(msg, 36, userBuf.length, userOff);
        putSecBuf(msg, 44, wsBuf.length, wsOff);
        putSecBuf(msg, 52, 0, total);
        msg.putInt(60, TYPE1_FLAGS | (targetInfo.length > 0 ? FLAG_TARGET_INFO : 0));
        msg.position(domainOff); msg.put(domainBuf);
        msg.position(userOff); msg.put(userBuf);
        msg.position(wsOff); msg.put(wsBuf);
        msg.position(lmOff); msg.put(lmResponse);
        msg.position(ntOff); msg.put(ntResponse);
        return Base64.encodeToString(msg.array(), Base64.NO_WRAP);
    }

    private static void putSecBuf(ByteBuffer buf, int fieldOff, int len, int dataOff) {
        buf.putShort(fieldOff, (short) len);
        buf.putShort(fieldOff + 2, (short) len);
        buf.putInt(fieldOff + 4, dataOff);
    }

    private static byte[] extractTimestamp(byte[] targetInfo) {
        int off = 0;
        while (off + 4 <= targetInfo.length) {
            int avId = (targetInfo[off] & 0xff) | ((targetInfo[off + 1] & 0xff) << 8);
            int avLen = (targetInfo[off + 2] & 0xff) | ((targetInfo[off + 3] & 0xff) << 8);
            off += 4;
            if (avId == 0) break;
            if (off + avLen > targetInfo.length) break;
            if (avId == 7 && avLen == 8) {
                byte[] ts = new byte[8];
                System.arraycopy(targetInfo, off, ts, 0, 8);
                return ts;
            }
            off += avLen;
        }
        return null;
    }

    private static byte[] hmacMd5(byte[] key, byte[] data) throws Exception {
        Mac mac = Mac.getInstance("HmacMD5");
        mac.init(new SecretKeySpec(key, "HmacMD5"));
        return mac.doFinal(data);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    /** RFC 1320 MD4. */
    static byte[] md4(byte[] input) {
        long bitLen = (long) input.length * 8L;
        int padLen = (56 - ((input.length + 1) % 64) + 64) % 64;
        byte[] padded = new byte[input.length + 1 + padLen + 8];
        System.arraycopy(input, 0, padded, 0, input.length);
        padded[input.length] = (byte) 0x80;
        ByteBuffer.wrap(padded, padded.length - 8, 8).order(ByteOrder.LITTLE_ENDIAN).putLong(bitLen);

        int a0 = 0x67452301, b0 = 0xefcdab89, c0 = 0x98badcfe, d0 = 0x10325476;
        int[] x = new int[16];
        int[] r1s = {3, 7, 11, 19};
        int[] r2idx = {0, 4, 8, 12, 1, 5, 9, 13, 2, 6, 10, 14, 3, 7, 11, 15};
        int[] r2s = {3, 5, 9, 13};
        int[] r3idx = {0, 8, 4, 12, 2, 10, 6, 14, 1, 9, 5, 13, 3, 11, 7, 15};
        int[] r3s = {3, 9, 11, 15};
        for (int off = 0; off < padded.length; off += 64) {
            for (int i = 0; i < 16; i++) {
                x[i] = ByteBuffer.wrap(padded, off + i * 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            }
            int a = a0, b = b0, c = c0, d = d0;
            for (int i = 0; i < 16; i++) {
                int s = r1s[i % 4];
                switch (i % 4) {
                    case 0: a = Integer.rotateLeft(a + f(b, c, d) + x[i], s); break;
                    case 1: d = Integer.rotateLeft(d + f(a, b, c) + x[i], s); break;
                    case 2: c = Integer.rotateLeft(c + f(d, a, b) + x[i], s); break;
                    default: b = Integer.rotateLeft(b + f(c, d, a) + x[i], s);
                }
            }
            for (int i = 0; i < 16; i++) {
                int k = r2idx[i], s = r2s[i % 4];
                switch (i % 4) {
                    case 0: a = Integer.rotateLeft(a + g(b, c, d) + x[k] + 0x5a827999, s); break;
                    case 1: d = Integer.rotateLeft(d + g(a, b, c) + x[k] + 0x5a827999, s); break;
                    case 2: c = Integer.rotateLeft(c + g(d, a, b) + x[k] + 0x5a827999, s); break;
                    default: b = Integer.rotateLeft(b + g(c, d, a) + x[k] + 0x5a827999, s);
                }
            }
            for (int i = 0; i < 16; i++) {
                int k = r3idx[i], s = r3s[i % 4];
                switch (i % 4) {
                    case 0: a = Integer.rotateLeft(a + h(b, c, d) + x[k] + 0x6ed9eba1, s); break;
                    case 1: d = Integer.rotateLeft(d + h(a, b, c) + x[k] + 0x6ed9eba1, s); break;
                    case 2: c = Integer.rotateLeft(c + h(d, a, b) + x[k] + 0x6ed9eba1, s); break;
                    default: b = Integer.rotateLeft(b + h(c, d, a) + x[k] + 0x6ed9eba1, s);
                }
            }
            a0 += a; b0 += b; c0 += c; d0 += d;
        }
        ByteBuffer out = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(a0); out.putInt(b0); out.putInt(c0); out.putInt(d0);
        return out.array();
    }

    private static int f(int x, int y, int z) { return (x & y) | (~x & z); }
    private static int g(int x, int y, int z) { return (x & y) | (x & z) | (y & z); }
    private static int h(int x, int y, int z) { return x ^ y ^ z; }
}
