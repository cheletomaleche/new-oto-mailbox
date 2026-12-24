package com.otogarment.otomail;

import android.util.Base64;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Direct POP3 (110, SPA/NTLM) + SMTP (587, SPA/NTLM) client for otogarment.com. No server in between. */
final class MailClient {
    static final String HOST = "otogarment.com";
    static final int POP_PORT = 110;
    static final int SMTP_PORT = 587;

    static final class Summary {
        int msgNum; String uid = ""; long size;
        String from = "", subject = "(無主旨)", date = "", snippet = "";
        boolean hasAttachment;
    }
    static final class Attachment {
        String name = "attachment", type = "application/octet-stream";
        byte[] data = new byte[0];
    }
    static final class Detail {
        Summary summary = new Summary();
        String to = "", cc = "", bodyText = "", bodyHtml = "";
        List<Attachment> attachments = new ArrayList<>();
    }

    // ---------- POP3 ----------
    static final class Pop3 implements AutoCloseable {
        private Socket socket;
        private InputStream in;
        private OutputStream out;

        void connect() throws Exception {
            socket = new Socket();
            socket.connect(new InetSocketAddress(HOST, POP_PORT), 15000);
            socket.setSoTimeout(60000);
            in = new BufferedInputStream(socket.getInputStream());
            out = socket.getOutputStream();
            String greeting = readLine();
            if (!greeting.startsWith("+OK")) throw new Exception("POP3 握手失敗：" + greeting);
        }

        void login(String user, String pass) throws Exception {
            String r1 = command("AUTH NTLM");
            if (r1.startsWith("-ERR")) {
                // SPA unsupported: fall back to plain USER/PASS (server also accepts it).
                String ru = command("USER " + user);
                if (!ru.startsWith("+OK")) throw new Exception(cleanErr(ru));
                String rp = command("PASS " + pass);
                if (!rp.startsWith("+OK")) throw new Exception("登入失敗：" + cleanErr(rp));
                return;
            }
            String r2 = command(Ntlm.type1Base64());
            if (!r2.startsWith("+")) throw new Exception("NTLM 握手失敗：" + r2);
            String challenge = r2.replaceFirst("^\\+\\s*", "").trim();
            String r3 = command(Ntlm.type3Base64(challenge, user, pass));
            if (!r3.startsWith("+OK")) throw new Exception("登入失敗（帳號或密碼錯誤）：" + cleanErr(r3));
        }

        int statCount() throws Exception {
            String r = command("STAT");
            String[] p = r.trim().split("\\s+");
            return p.length > 1 ? Integer.parseInt(p[1]) : 0;
        }

        Map<Integer, Long> list() throws Exception {
            Map<Integer, Long> map = new HashMap<>();
            for (String line : multiline("LIST").split("\r?\n")) {
                String[] p = line.trim().split("\\s+");
                if (p.length >= 2) {
                    try { map.put(Integer.parseInt(p[0]), Long.parseLong(p[1])); } catch (NumberFormatException ignored) {}
                }
            }
            return map;
        }

        Map<Integer, String> uidl() throws Exception {
            Map<Integer, String> map = new LinkedHashMap<>();
            for (String line : multiline("UIDL").split("\r?\n")) {
                int sp = line.trim().indexOf(' ');
                if (sp > 0) {
                    try {
                        map.put(Integer.parseInt(line.trim().substring(0, sp)),
                                line.trim().substring(sp + 1).trim());
                    } catch (NumberFormatException ignored) {}
                }
            }
            return map;
        }

        byte[] top(int msgNum, int lines) throws Exception {
            return multilineBytes("TOP " + msgNum + " " + lines);
        }

        byte[] retr(int msgNum) throws Exception {
            return multilineBytes("RETR " + msgNum);
        }

        private String command(String cmd) throws Exception {
            out.write((cmd + "\r\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            return readLine();
        }

        private String multiline(String cmd) throws Exception {
            return new String(multilineBytes(cmd), StandardCharsets.ISO_8859_1);
        }

        private byte[] multilineBytes(String cmd) throws Exception {
            String status = command(cmd);
            if (!status.startsWith("+OK")) throw new Exception(cleanErr(status));
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            while (true) {
                byte[] line = readLineBytes();
                if (line.length == 1 && line[0] == '.') break;
                if (line.length >= 2 && line[0] == '.' && line[1] == '.') {
                    body.write(line, 1, line.length - 1);
                } else {
                    body.write(line);
                }
                body.write('\r'); body.write('\n');
            }
            return body.toByteArray();
        }

        private String readLine() throws Exception {
            return new String(readLineBytes(), StandardCharsets.UTF_8);
        }

        private byte[] readLineBytes() throws IOException {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            int prev = -1;
            while (true) {
                int c = in.read();
                if (c == -1) throw new IOException("伺服器中斷連線");
                if (prev == '\r' && c == '\n') {
                    byte[] all = buf.toByteArray();
                    byte[] line = new byte[all.length - 1];
                    System.arraycopy(all, 0, line, 0, line.length);
                    return line;
                }
                buf.write(c);
                prev = c;
            }
        }

        private static String cleanErr(String r) {
            return r.replaceFirst("^-ERR\\s*", "");
        }

        @Override public void close() {
            try { if (out != null) { out.write("QUIT\r\n".getBytes(StandardCharsets.UTF_8)); out.flush(); } } catch (Exception ignored) {}
            try { if (socket != null) socket.close(); } catch (Exception ignored) {}
        }
    }

    static List<Summary> fetchInbox(String user, String pass, int limit) throws Exception {
        try (Pop3 pop = new Pop3()) {
            pop.connect();
            pop.login(user, pass);
            int count = pop.statCount();
            List<Summary> result = new ArrayList<>();
            if (count == 0) return result;
            Map<Integer, Long> sizes = pop.list();
            Map<Integer, String> uids = pop.uidl();
            int start = Math.max(1, count - limit + 1);
            for (int n = count; n >= start; n--) {
                Summary s = new Summary();
                s.msgNum = n;
                s.uid = uids.containsKey(n) ? uids.get(n) : "msg-" + n;
                s.size = sizes.containsKey(n) ? sizes.get(n) : 0;
                try {
                    byte[] raw = pop.top(n, 20);
                    Detail d = parse(raw, true);
                    s.from = d.summary.from;
                    s.subject = d.summary.subject;
                    s.date = d.summary.date;
                    s.snippet = d.summary.snippet;
                    s.hasAttachment = d.summary.hasAttachment;
                } catch (Exception e) {
                    s.subject = "(讀取標頭失敗)";
                    s.snippet = e.getMessage() == null ? "" : e.getMessage();
                }
                result.add(s);
            }
            return result;
        }
    }

    static Detail fetchDetail(String user, String pass, String uid, int msgNumHint) throws Exception {
        try (Pop3 pop = new Pop3()) {
            pop.connect();
            pop.login(user, pass);
            Map<Integer, String> uids = pop.uidl();
            int target = msgNumHint;
            for (Map.Entry<Integer, String> e : uids.entrySet()) {
                if (e.getValue().equals(uid)) { target = e.getKey(); break; }
            }
            if (target < 1) throw new Exception("找不到這封信（可能已被刪除）");
            byte[] raw = pop.retr(target);
            Detail d = parse(raw, false);
            d.summary.msgNum = target;
            d.summary.uid = uid;
            return d;
        }
    }

    /** Returns UIDL map (msgNum -> uid) after login; used by background polling. */
    static Map<Integer, String> fetchUidls(String user, String pass) throws Exception {
        try (Pop3 pop = new Pop3()) {
            pop.connect();
            pop.login(user, pass);
            return pop.uidl();
        }
    }

    static Summary fetchSummaryByUid(String user, String pass, String uid) throws Exception {
        try (Pop3 pop = new Pop3()) {
            pop.connect();
            pop.login(user, pass);
            Map<Integer, String> uids = pop.uidl();
            for (Map.Entry<Integer, String> e : uids.entrySet()) {
                if (e.getValue().equals(uid)) {
                    Detail d = parse(pop.top(e.getKey(), 5), true);
                    d.summary.msgNum = e.getKey();
                    d.summary.uid = uid;
                    return d.summary;
                }
            }
            return null;
        }
    }

    // ---------- SMTP ----------
    /** Returns the server's acceptance response (e.g. "250 2.6.0 ... Queued mail for delivery"). */
    static String send(String user, String pass, String fromEmail,
                     List<String> to, List<String> cc, String subject, String body) throws Exception {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(HOST, SMTP_PORT), 15000);
            socket.setSoTimeout(60000);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();
            expect(in, 220);
            smtpCmd(out, in, "EHLO otomail.local", 250);
            String r = smtpCmd(out, in, "AUTH NTLM " + Ntlm.type1Base64(), -1);
            if (!r.startsWith("334")) throw new Exception("SMTP NTLM 握手失敗：" + r);
            String challenge = r.substring(3).trim();
            smtpCmd(out, in, Ntlm.type3Base64(challenge, user, pass), 235);
            smtpCmd(out, in, "MAIL FROM:<" + fromEmail + ">", 250);
            for (String addr : to) smtpCmd(out, in, "RCPT TO:<" + addr + ">", 250);
            for (String addr : cc) smtpCmd(out, in, "RCPT TO:<" + addr + ">", 250);
            smtpCmd(out, in, "DATA", 354);
            StringBuilder msg = new StringBuilder();
            String domain = fromEmail.contains("@")
                    ? fromEmail.substring(fromEmail.indexOf('@') + 1) : "otogarment.com";
            java.text.SimpleDateFormat dateFmt =
                    new java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US);
            msg.append("From: ").append(fromEmail).append("\r\n");
            msg.append("To: ").append(join(to)).append("\r\n");
            if (!cc.isEmpty()) msg.append("Cc: ").append(join(cc)).append("\r\n");
            msg.append("Subject: ").append(encodeHeader(subject)).append("\r\n");
            msg.append("Date: ").append(dateFmt.format(new java.util.Date())).append("\r\n");
            msg.append("Message-ID: <").append(System.currentTimeMillis())
                    .append(".").append(java.util.UUID.randomUUID().toString().replace("-", ""))
                    .append("@").append(domain).append(">\r\n");
            msg.append("X-Mailer: OTO MAIL Android\r\n");
            msg.append("MIME-Version: 1.0\r\n");
            msg.append("Content-Type: text/plain; charset=UTF-8\r\n");
            msg.append("Content-Transfer-Encoding: base64\r\n\r\n");
            msg.append(Base64.encodeToString(body.getBytes(StandardCharsets.UTF_8), Base64.DEFAULT));
            if (!msg.toString().endsWith("\r\n")) msg.append("\r\n");
            msg.append(".\r\n");
            out.write(msg.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
            String accepted = readSmtpResponse(in);
            if (!accepted.startsWith("250")) throw new Exception("SMTP 錯誤：" + accepted);
            try { smtpCmd(out, in, "QUIT", -1); } catch (Exception ignored) {}
            return accepted;
        } finally {
            try { socket.close(); } catch (Exception ignored) {}
        }
    }

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    private static String smtpCmd(OutputStream out, InputStream in, String cmd, int expectCode) throws Exception {
        out.write((cmd + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
        String resp = readSmtpResponse(in);
        if (expectCode > 0 && !resp.startsWith(String.valueOf(expectCode))) {
            throw new Exception("SMTP 錯誤：" + resp);
        }
        return resp;
    }

    private static void expect(InputStream in, int code) throws Exception {
        String resp = readSmtpResponse(in);
        if (!resp.startsWith(String.valueOf(code))) throw new Exception("SMTP 錯誤：" + resp);
    }

    private static String readSmtpResponse(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        while (true) {
            String line = readAsciiLine(in);
            sb.append(line);
            if (line.length() < 4 || line.charAt(3) != '-') break;
            sb.append('\n');
        }
        return sb.toString();
    }

    private static String readAsciiLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int prev = -1;
        while (true) {
            int c = in.read();
            if (c == -1) throw new IOException("SMTP 伺服器中斷連線");
            if (prev == '\r' && c == '\n') {
                byte[] all = buf.toByteArray();
                return new String(all, 0, all.length - 1, StandardCharsets.UTF_8);
            }
            buf.write(c);
            prev = c;
        }
    }

    private static String encodeHeader(String s) {
        boolean ascii = true;
        for (char c : s.toCharArray()) if (c > 127) { ascii = false; break; }
        if (ascii) return s;
        return "=?UTF-8?B?" + Base64.encodeToString(s.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP) + "?=";
    }

    // ---------- MIME parsing ----------
    static Detail parse(byte[] raw, boolean headersOnly) {
        Detail d = new Detail();
        ParsedPart root = parsePart(raw);
        d.summary.from = decodeWords(header(root, "from"));
        String subj = decodeWords(header(root, "subject"));
        d.summary.subject = subj.isEmpty() ? "(無主旨)" : subj;
        d.summary.date = header(root, "date");
        d.to = decodeWords(header(root, "to"));
        d.cc = decodeWords(header(root, "cc"));
        StringBuilder text = new StringBuilder();
        StringBuilder html = new StringBuilder();
        collect(root, text, html, d.attachments);
        d.bodyText = text.toString().trim();
        d.bodyHtml = html.toString().trim();
        String snip = d.bodyText.replaceAll("\\s+", " ").trim();
        if (snip.isEmpty() && !d.bodyHtml.isEmpty()) {
            snip = stripHtml(d.bodyHtml).replaceAll("\\s+", " ").trim();
        }
        d.summary.snippet = snip.length() > 120 ? snip.substring(0, 120) : snip;
        String ct = header(root, "content-type").toLowerCase(Locale.ROOT);
        d.summary.hasAttachment = !d.attachments.isEmpty() || ct.contains("multipart/mixed");
        return d;
    }

    private static final class ParsedPart {
        Map<String, String> headers = new LinkedHashMap<>();
        byte[] body = new byte[0];
        List<ParsedPart> children = new ArrayList<>();
    }

    private static ParsedPart parsePart(byte[] raw) {
        ParsedPart part = new ParsedPart();
        int split = indexOfHeaderEnd(raw);
        byte[] headBytes;
        byte[] bodyBytes;
        if (split < 0) {
            headBytes = raw;
            bodyBytes = new byte[0];
        } else {
            headBytes = new byte[split];
            System.arraycopy(raw, 0, headBytes, 0, split);
            int bodyStart = split;
            while (bodyStart < raw.length && (raw[bodyStart] == '\r' || raw[bodyStart] == '\n')) {
                // skip exactly the blank-line separator (up to 4 bytes)
                if (bodyStart - split >= 4) break;
                bodyStart++;
                if (bodyStart - split >= 2 && raw[bodyStart - 1] == '\n') {
                    // one CRLF or LF consumed as part of separator check below
                    if (bodyStart - split == 2 || bodyStart - split == 4) break;
                }
            }
            bodyBytes = new byte[Math.max(0, raw.length - bodyStart)];
            System.arraycopy(raw, bodyStart, bodyBytes, 0, bodyBytes.length);
        }
        String head = new String(headBytes, StandardCharsets.ISO_8859_1);
        String currentName = null;
        StringBuilder currentVal = new StringBuilder();
        for (String line : head.split("\r?\n")) {
            if ((line.startsWith(" ") || line.startsWith("\t")) && currentName != null) {
                currentVal.append(' ').append(line.trim());
            } else {
                if (currentName != null) part.headers.put(currentName, currentVal.toString().trim());
                int colon = line.indexOf(':');
                if (colon > 0) {
                    currentName = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                    currentVal = new StringBuilder(line.substring(colon + 1).trim());
                } else {
                    currentName = null;
                    currentVal = new StringBuilder();
                }
            }
        }
        if (currentName != null) part.headers.put(currentName, currentVal.toString().trim());
        part.body = bodyBytes;

        String ct = header(part, "content-type");
        String boundary = param(ct, "boundary");
        if (ct.toLowerCase(Locale.ROOT).startsWith("multipart/") && boundary != null) {
            String bodyStr = new String(bodyBytes, StandardCharsets.ISO_8859_1);
            String delim = "--" + boundary;
            int idx = 0;
            while (true) {
                int start = bodyStr.indexOf(delim, idx);
                if (start < 0) break;
                int afterDelim = start + delim.length();
                if (bodyStr.startsWith("--", afterDelim)) break;
                int partStart = afterDelim;
                while (partStart < bodyStr.length()
                        && (bodyStr.charAt(partStart) == '\r' || bodyStr.charAt(partStart) == '\n')) partStart++;
                int next = bodyStr.indexOf("\n" + delim, partStart);
                if (next < 0) next = bodyStr.length();
                String segment = bodyStr.substring(partStart, next);
                if (segment.endsWith("\r")) segment = segment.substring(0, segment.length() - 1);
                part.children.add(parsePart(segment.getBytes(StandardCharsets.ISO_8859_1)));
                idx = next + 1;
            }
        }
        return part;
    }

    private static int indexOfHeaderEnd(byte[] raw) {
        for (int i = 0; i + 3 < raw.length; i++) {
            if (raw[i] == '\r' && raw[i + 1] == '\n' && raw[i + 2] == '\r' && raw[i + 3] == '\n') return i;
        }
        for (int i = 0; i + 1 < raw.length; i++) {
            if (raw[i] == '\n' && raw[i + 1] == '\n') return i;
        }
        return -1;
    }

    private static void collect(ParsedPart part, StringBuilder text, StringBuilder html,
                                List<Attachment> attachments) {
        if (!part.children.isEmpty()) {
            for (ParsedPart child : part.children) collect(child, text, html, attachments);
            return;
        }
        String ct = header(part, "content-type");
        String type = ct.isEmpty() ? "text/plain" : ct.split(";")[0].trim().toLowerCase(Locale.ROOT);
        String disposition = header(part, "content-disposition").toLowerCase(Locale.ROOT);
        String filename = param(header(part, "content-disposition"), "filename");
        if (filename == null) filename = param(ct, "name");
        byte[] decoded = decodeTransfer(part.body, header(part, "content-transfer-encoding"));
        boolean isAttachment = disposition.contains("attachment") || filename != null
                || (!type.startsWith("text/") && !type.startsWith("multipart/"));
        if (isAttachment) {
            Attachment a = new Attachment();
            a.name = filename != null ? decodeWords(filename) : "attachment";
            a.type = type;
            a.data = decoded;
            attachments.add(a);
        } else if (type.equals("text/html")) {
            if (html.length() == 0) html.append(decodeCharset(decoded, param(ct, "charset")));
        } else {
            if (text.length() == 0) text.append(decodeCharset(decoded, param(ct, "charset")));
        }
    }

    private static byte[] decodeTransfer(byte[] body, String encoding) {
        String enc = encoding.trim().toLowerCase(Locale.ROOT);
        try {
            if (enc.equals("base64")) {
                return Base64.decode(new String(body, StandardCharsets.ISO_8859_1), Base64.DEFAULT);
            }
            if (enc.equals("quoted-printable")) {
                return decodeQuotedPrintable(body);
            }
        } catch (Exception ignored) {}
        return body;
    }

    private static byte[] decodeQuotedPrintable(byte[] body) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < body.length; i++) {
            if (body[i] == '=' && i + 2 < body.length) {
                if (body[i + 1] == '\r' && body[i + 2] == '\n') { i += 2; continue; }
                if (body[i + 1] == '\n') { i += 1; continue; }
                int hi = Character.digit((char) body[i + 1], 16);
                int lo = Character.digit((char) body[i + 2], 16);
                if (hi >= 0 && lo >= 0) {
                    out.write((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            out.write(body[i]);
        }
        return out.toByteArray();
    }

    private static String decodeCharset(byte[] bytes, String charset) {
        Charset cs = StandardCharsets.UTF_8;
        if (charset != null && !charset.isEmpty()) {
            try { cs = Charset.forName(charset.trim()); } catch (Exception ignored) {}
        }
        return new String(bytes, cs);
    }

    private static String header(ParsedPart part, String name) {
        String v = part.headers.get(name);
        return v == null ? "" : v;
    }

    private static String param(String headerValue, String name) {
        if (headerValue == null || headerValue.isEmpty()) return null;
        Pattern p = Pattern.compile("(?i)" + Pattern.quote(name) + "\\*?\\s*=\\s*\"?([^\";]+)\"?");
        Matcher m = p.matcher(headerValue);
        if (!m.find()) return null;
        String v = m.group(1).trim();
        // RFC 2231 charset''value
        int q1 = v.indexOf('\'');
        if (q1 > 0) {
            int q2 = v.indexOf('\'', q1 + 1);
            if (q2 > q1) {
                String cs = v.substring(0, q1);
                String rest = v.substring(q2 + 1);
                try {
                    return java.net.URLDecoder.decode(rest, cs);
                } catch (Exception ignored) {
                    return rest;
                }
            }
        }
        return v;
    }

    private static final Pattern ENCODED_WORD =
            Pattern.compile("=\\?([^?]+)\\?([bBqQ])\\?([^?]*)\\?=");

    static String decodeWords(String s) {
        if (s == null) return "";
        Matcher m = ENCODED_WORD.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String charset = m.group(1);
            String enc = m.group(2);
            String data = m.group(3);
            String decoded;
            try {
                byte[] bytes;
                if (enc.equalsIgnoreCase("B")) {
                    bytes = Base64.decode(data, Base64.DEFAULT);
                } else {
                    bytes = decodeQuotedPrintable(data.replace('_', ' ').getBytes(StandardCharsets.ISO_8859_1));
                }
                decoded = decodeCharset(bytes, charset);
            } catch (Exception e) {
                decoded = m.group(0);
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(decoded));
        }
        m.appendTail(sb);
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    static String stripHtml(String html) {
        String s = html.replaceAll("(?is)<style.*?</style>", " ");
        s = s.replaceAll("(?is)<script.*?</script>", " ");
        s = s.replaceAll("(?i)<br\\s*/?>", "\n");
        s = s.replaceAll("(?i)</(p|div|tr|li|h[1-6]|blockquote)>", "\n");
        s = s.replaceAll("<[^>]+>", "");
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'");
        return s.replaceAll("\n{3,}", "\n\n").trim();
    }
}
