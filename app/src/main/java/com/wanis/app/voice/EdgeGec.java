package com.wanis.app.voice;

/**
 * The Sec-MS-GEC token the free neural voice service asks for.
 *
 * This is a straight port of the token module in his own repository
 * (alakreb-dev/alakreb-ai-api, lib/gec.js), which is itself a port of the
 * reference client. It is not standard SHA-256: a few round constants and the
 * second half of the mixing are altered, so the only correct way to move it is
 * line for line.
 *
 * Verified, not assumed: a Python port of the same file was compared against the
 * JavaScript original on three fixed timestamps and matched byte for byte, and
 * this Java port is compiled and checked against those same three vectors (see
 * tools/gec-check). If the service ever starts refusing the token, that check is
 * where to look first.
 */
public final class EdgeGec {

    private static final long M = 0xFFFFFFFFL;
    private static final int[] INITIAL = {
            0x6A09E667, 0xBB67AE85, 0x3C6EF372, 0xA54FF53A,
            0x510E527F, 0x9B05688C, 0x1F83D9AB, 0x5BE0CD19};
    private static final int[] STATE = {
            0xFD9FBEA2, 0x91243CE7, 0xBE499094, 0xCD2E1E0A,
            0x6C006F49, 0x04BD35AB, 0xFEB0A7E4, 0x03EFFBD2};
    private static final int[] SCHEDULE = {
            0xEB24BF9E, 0x1558691F, 0xA0C09EE2, 0x0CFA32BA, 0xA622EE8C,
            0xD1DD9491, 0xC0DD25A0, 0xF9E70AB6, 0xF0C31573, 0x7058CE4E,
            0x7188E606, 0x00E5AB33, 0xD258B060, 0x72766564};
    private static final int[] RC = {
            0x428A2F98, 0x71374491, 0xB5C0FBCF, 0xE9B5DBA5, 0x3956C25B, 0x59F111F1,
            0x923F82A4, 0xAB1C5ED5, 0xD807AA98, 0x12835B01, 0x243185BE, 0x550C7DC3,
            0x72BE5D74, 0x80DEB1FE, 0x9BDC06A7, 0xC19BF174, 0xE49B69C1, 0xEFBE4786,
            0x0FC19DC6, 0x240CA1CC, 0x2DE92C6F, 0x4A7484AA, 0x5CB0A9DC, 0x76F988DA,
            0x983E5152, 0xA831C66D, 0xB00327C8, 0xBF597FC7, 0xC6E00BF3, 0xD5A79147,
            0x06CA6351, 0x14292967, 0x27B70A85, 0x2E1B2138, 0x4D2C6DFC, 0x53380D13,
            0x650A7354, 0x766A0ABB, 0x81C2C92E, 0x92722C85, 0xA2BFE8A1, 0xA81A664B,
            0xC24B8B70, 0xC76C51A3, 0xD192E819, 0xD6990624, 0xF40E3585, 0x106AA070,
            0x19A4C116, 0x1E376C08, 0x2748774C, 0x34B0BCB5, 0x391C0CB3, 0x4ED8AA4A,
            0x5B9CCA4F, 0x682E6FF3, 0x748F82EE, 0x78A5636F, 0x84C87814, 0x8CC70208,
            0x90BEFFFA, 0xA4506CEB, 0xBEF9A3F7, 0xC67178F2};
    private static final int ADJ = 0xC9DC06A7;
    private static final int SIG0_ADJ = 0x059C0B80;
    private static final int SIG1_ADJ = 0x000B92C0;
    private static final long CS64_FACTOR = 0x82893933L;
    private static final long CS64_ADJ0 = 0xF2F90B1AL;
    private static final long CS64_ADJ1 = 0x0B1A0000L;
    private static final int[][] CS64 = {
            {0xE82E91B1, 0xB32700D0}, {0x44DE24C6, 0x88DFF51D}, {0x3BEB65BC, 0x29514038},
            {0xC89C5933, 0xB328CBDF}, {0x8D1EC211, 0xD405B4D5}, {0x314EF5D5, 0x26E55F3C},
            {0xE92491B1, 0x607801C6}, {0xF0A5B9D5, 0x82B2C1FB}, {0x06064CF3, 0xFA51A3DA},
            {0xDA79FA60, 0x207CC464}, {0xBED20560, 0x3C3C74F3}, {0x89F9C9F8, 0xD2D14B61},
            {0x35FA38C6, 0xBB04A2C1}, {0xCB49E3C6, 0xC5626167}};

    public static final String TRUSTED_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4";

    private EdgeGec() { }

    private static int rol16(int v) { return (v << 16) | (v >>> 16); }

    private static int rotr(int v, int n) { return (v >>> n) | (v << (32 - n)); }

    private static int sigma0(int v) { return rotr(v, 7) ^ rotr(v, 18) ^ (v >>> 3); }

    private static int sigma1(int v) { return rotr(v, 17) ^ rotr(v, 19) ^ (v >>> 10); }

    private static int S0(int a) { return rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22); }

    private static int S1(int e) { return rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25); }

    private static int[] rounds(int[] state, int[] w, int first, int[] consts) {
        int a = state[0], b = state[1], c = state[2], d = state[3];
        int e = state[4], f = state[5], g = state[6], h = state[7];
        for (int i = first; i < 64; i++) {
            int t1 = h + S1(e) + (g ^ (e & (f ^ g))) + consts[i] + w[i];
            int t2 = S0(a) + ((a & b) | (c & (a | b)));
            h = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2;
        }
        return new int[]{a, b, c, d, e, f, g, h};
    }

    private static void expand(int[] w, int from) {
        for (int i = from; i < 64; i++) {
            w[i] = sigma1(w[i - 2]) + w[i - 7] + sigma0(w[i - 15]) + w[i - 16];
        }
    }

    private static int be(byte[] b, int off, int n) {
        int v = 0;
        for (int i = 0; i < n; i++) v = (v << 8) | (b[off + i] & 0xFF);
        return v;
    }

    private static int[] shaInit(byte[] data) {
        int[] w = new int[64];
        w[14] = be(data, 0, 3);
        w[15] = be(data, 3, 4);
        for (int i = 16; i < 30; i++) {
            int v = SCHEDULE[i - 16];
            if (i - 2 >= 14) v += (i == 16) ? (sigma1(w[i - 2]) ^ SIG1_ADJ) : sigma1(w[i - 2]);
            if (i - 7 >= 14) v += w[i - 7];
            if (i - 15 >= 14) v += (i == 29) ? (sigma0(w[i - 15]) ^ SIG0_ADJ) : sigma0(w[i - 15]);
            w[i] = v;
        }
        w[30] = sigma1(w[28]) + w[23] + sigma0(w[15]) + w[14] + ADJ - RC[14];
        expand(w, 31);
        int[] blockRc = RC.clone();
        blockRc[14] = ADJ;
        int[] working = rounds(STATE, w, 14, blockRc);
        int[] out = new int[8];
        for (int i = 0; i < 8; i++) out[i] = INITIAL[i] + working[i];
        return out;
    }

    private static byte[] shaDigest(byte[] data) {
        int length = 57 + data.length;
        int padLen = (((55 - length) % 64) + 64) % 64;
        byte[] tail = new byte[data.length - 7 + 1 + padLen + 8];
        System.arraycopy(data, 7, tail, 0, data.length - 7);
        tail[data.length - 7] = (byte) 0x80;
        long bits = (long) length * 8;
        for (int i = 0; i < 8; i++) {
            tail[tail.length - 1 - i] = (byte) ((bits >>> (8 * i)) & 0xFF);
        }
        int[] state = shaInit(data);
        for (int off = 0; off < tail.length; off += 64) {
            int[] w = new int[64];
            for (int i = 0; i < 16; i++) w[i] = be(tail, off + i * 4, 4);
            expand(w, 16);
            int[] working = rounds(state, w, 0, RC);
            for (int i = 0; i < 8; i++) state[i] += working[i];
        }
        byte[] out = new byte[32];
        for (int i = 0; i < 8; i++) {
            out[i * 4] = (byte) (state[i] >>> 24);
            out[i * 4 + 1] = (byte) (state[i] >>> 16);
            out[i * 4 + 2] = (byte) (state[i] >>> 8);
            out[i * 4 + 3] = (byte) state[i];
        }
        return out;
    }

    private static int le32(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16) | ((b[off + 3] & 0xFF) << 24);
    }

    private static long mul(int a, int b) {
        return ((a & M) * (b & M)) & M;
    }

    private static long[] cs64(byte[] data, byte[] digest) {
        long ka = (le32(digest, 0) & M) | 1L;
        long kb = (le32(digest, 4) & M) | 1L;
        long f0 = (ka * CS64_FACTOR) & M;
        long f1 = (kb * CS64_FACTOR) & M;
        long[] factors = {f0, f1};

        int dataWords = ((data.length + 1) + 3) / 4;
        int total = CS64.length + dataWords;
        if (total % 2 != 0) total++;
        long[] terms = new long[total];
        long[] offsets = new long[total];

        for (int i = 0; i < CS64.length; i++) {
            terms[i] = mul(CS64[i][0], (int) factors[i % 2]);
            offsets[i] = CS64[i][1] & M;
        }
        byte[] padded = new byte[((data.length + 1) + 3) / 4 * 4];
        padded[0] = 0;
        System.arraycopy(data, 0, padded, 1, data.length);
        for (int i = 0; i < dataWords; i++) {
            int word = le32(padded, i * 4);
            long term = (word & M) * (i % 2 == 0 ? ka : kb);
            long offset = rol16(word) & M;
            offset = (offset * (i % 2 == 0 ? 0xEF0569FBL : 0xC31713DBL)) & M;
            if (i == 0) {
                term += CS64_ADJ0 * f0;
                offset = (offset + CS64_ADJ1) & M;
            }
            terms[CS64.length + i] = term & M;
            offsets[CS64.length + i] = offset;
        }

        long swapAcc = 0, swapLast = 0, state = 0, acc = 0;
        for (int i = 0; i + 1 < terms.length; i += 2) {
            long x = terms[i], y = terms[i + 1];
            int t = rol16((int) ((offsets[i] + x) & M));
            long q = mul(t, 0x76F50F34);
            swapAcc += (mul(rol16((int) q), 0xC3EFEA97) + q) & M;
            t = rol16((int) ((offsets[i + 1] + y) & M));
            q = mul(t, 0x1881CE3C);
            swapLast = (mul(rol16((int) q), 0x35BD1EC9) + q) & M;
            swapAcc = (swapAcc + swapLast) & M;

            state = ((state & M) * ka + x) & M;
            state = mul(rol16((int) state), 0xCF98B111);
            state = mul(rol16((int) state), 0x87085B9F);
            state = mul(rol16((int) state), 0x12CEB96D);
            state = mul(rol16((int) state), 0x257E1D83);
            acc += state;
            long tt = ((state & M) * kb + y) & M;
            tt = mul(rol16((int) tt), 0xA27416F5);
            tt = mul(rol16((int) tt), 0xD38396FF);
            state = mul(rol16((int) mul(rol16((int) tt), 0x7C932B89)), 0xBFA49F69);
            acc = (acc + state) & M;
        }
        return new long[]{swapLast ^ state, swapAcc ^ acc};
    }

    /** The token for a given second, in the form the service expects. */
    public static String token(long unixSeconds) {
        long ticks = unixSeconds + 11644473600L;
        ticks -= ticks % 300L;
        ticks *= 10000000L;
        byte[] data = (ticks + TRUSTED_TOKEN).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] digest = shaDigest(data);
        long[] cs = cs64(data, digest);
        byte[] head = new byte[8];
        for (int i = 0; i < 4; i++) {
            head[i] = (byte) (cs[0] >>> (8 * i));
            head[4 + i] = (byte) (cs[1] >>> (8 * i));
        }
        return hex(head).toUpperCase(java.util.Locale.ROOT) + "-"
                + hex(digest).toUpperCase(java.util.Locale.ROOT);
    }

    public static String token() {
        return token(System.currentTimeMillis() / 1000L);
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte v : b) sb.append(String.format("%02x", v & 0xFF));
        return sb.toString();
    }
}
