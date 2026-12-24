package com.otogarment.otomail;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private String username = "";
    private String password = "";
    private List<MailClient.Summary> inbox = new ArrayList<>();
    private ProgressBar progress;

    private static final int IVORY = Color.rgb(250, 248, 243);
    private static final int INK = Color.rgb(38, 36, 32);
    private static final int MUTED = Color.rgb(120, 115, 105);
    private static final int ACCENT = Color.rgb(21, 101, 192);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        PollJobService.ensureChannel(this);
        if (CredStore.hasCredentials(this)) {
            username = CredStore.username(this);
            password = CredStore.password(this);
            showInbox(true);
        } else {
            showLogin("");
        }
    }

    // ---------- helpers ----------
    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(IVORY);
        layout.setPadding(dp(16), dp(16), dp(16), dp(16));
        return layout;
    }

    private TextView text(String s, float size, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(size);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private Button button(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        return b;
    }

    private EditText input(String hint, boolean isPassword) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setSingleLine(!hint.equals("內容"));
        if (isPassword) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        return et;
    }

    private LinearLayout header(String title, Button... actions) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView tv = text(title, 20, INK, true);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tv);
        for (Button b : actions) row.addView(b);
        return row;
    }

    private void setBusy(LinearLayout root, boolean busy) {
        if (progress != null && progress.getParent() == root) {
            progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        }
    }

    private ProgressBar addProgress(LinearLayout root) {
        progress = new ProgressBar(this);
        progress.setVisibility(View.GONE);
        root.addView(progress);
        return progress;
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    private String fromEmail() {
        String u = username.trim();
        if (u.contains("\\")) u = u.substring(u.indexOf('\\') + 1);
        if (u.contains("@")) return u;
        return u + "@otogarment.com";
    }

    private GradientDrawable rounded(int fill, int stroke, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp((int) radiusDp));
        if (stroke != 0) d.setStroke(dp(1), stroke);
        return d;
    }

    private void styleInput(EditText et) {
        et.setBackground(rounded(Color.WHITE, Color.rgb(210, 215, 225), 12));
        et.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(10));
        et.setLayoutParams(lp);
    }

    // ---------- login (AI Studio layout) ----------
    private void showLogin(String error) {
        LinearLayout root = column();
        root.setBackgroundColor(Color.rgb(243, 245, 249));
        // Logo row
        LinearLayout logoRow = new LinearLayout(this);
        logoRow.setOrientation(LinearLayout.HORIZONTAL);
        logoRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView logo = text("✉", 18, Color.WHITE, true);
        logo.setGravity(Gravity.CENTER);
        logo.setBackground(rounded(Color.rgb(15, 23, 42), 0, 10));
        logo.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        logoRow.addView(logo);
        TextView brand = text("  OTO MAIL", 19, INK, true);
        brand.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        logoRow.addView(brand);
        logoRow.addView(text("手機直連版", 13, MUTED, false));
        root.addView(logoRow);

        // Card
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(Color.WHITE, Color.rgb(226, 232, 240), 20));
        card.setPadding(dp(22), dp(22), dp(22), dp(22));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.setMargins(0, dp(18), 0, 0);
        card.setLayoutParams(cardLp);
        root.addView(card);

        card.addView(text("登入郵件工作台", 25, Color.rgb(15, 23, 42), true));
        card.addView(text("支援 OTO 企業信箱 POP3 / SMTP，手機直連、不經中繼伺服器。", 14, MUTED, false));

        // Tabs (OTO only in this build)
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackground(rounded(Color.rgb(241, 245, 249), 0, 12));
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabsLp.setMargins(0, dp(16), 0, dp(14));
        tabs.setLayoutParams(tabsLp);
        TextView tabOto = text("OTO 企業信箱", 14, INK, true);
        tabOto.setGravity(Gravity.CENTER);
        tabOto.setBackground(rounded(Color.WHITE, 0, 9));
        tabOto.setPadding(0, dp(9), 0, dp(9));
        tabOto.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tabs.addView(tabOto);
        for (String label : new String[]{"Gmail", "其他外部信箱"}) {
            TextView tab = text(label, 14, MUTED, false);
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(0, dp(9), 0, dp(9));
            tab.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            tab.setOnClickListener(v -> toast("原生直連版目前只支援 OTO 企業信箱"));
            tabs.addView(tab);
        }
        card.addView(tabs);

        addProgress(card);
        card.addView(text("帳號", 14, INK, true));
        EditText userEt = input("apolohuang", false);
        userEt.setText(CredStore.username(this).isEmpty() ? "apolohuang" : CredStore.username(this));
        styleInput(userEt);
        card.addView(userEt);
        TextView emailHint = text("", 13, MUTED, false);
        card.addView(emailHint);
        Runnable updateHint = () -> {
            String u = userEt.getText().toString().trim();
            emailHint.setText("信箱地址：" + (u.contains("@") ? u : u + "@otogarment.com"));
        };
        updateHint.run();
        userEt.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { updateHint.run(); }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });

        card.addView(text("密碼", 14, INK, true));
        EditText passEt = input("輸入信箱密碼", true);
        styleInput(passEt);
        card.addView(passEt);
        card.addView(text("密碼只加密存在這支手機裡（Android Keystore），不會送到任何中繼伺服器。", 13, MUTED, false));

        TextView serverBox = text("伺服器連線設定\nPOP3 otogarment.com:110（SPA）· SMTP otogarment.com:587（SPA）", 13, MUTED, false);
        serverBox.setBackground(rounded(Color.rgb(248, 250, 252), Color.rgb(226, 232, 240), 12));
        serverBox.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbLp.setMargins(0, dp(14), 0, dp(14));
        serverBox.setLayoutParams(sbLp);
        card.addView(serverBox);

        if (!error.isEmpty()) card.addView(text(error, 14, Color.rgb(183, 28, 28), false));

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button testBtn = button("測試連線");
        testBtn.setBackground(rounded(Color.WHITE, Color.rgb(203, 213, 225), 12));
        testBtn.setTextColor(INK);
        LinearLayout.LayoutParams testLp = new LinearLayout.LayoutParams(0, dp(52), 1f);
        testLp.setMargins(0, 0, dp(10), 0);
        testBtn.setLayoutParams(testLp);
        Button loginBtn = button("登入信箱");
        loginBtn.setBackground(rounded(Color.rgb(37, 99, 235), 0, 12));
        loginBtn.setTextColor(Color.WHITE);
        loginBtn.setLayoutParams(new LinearLayout.LayoutParams(0, dp(52), 1.4f));
        btnRow.addView(testBtn);
        btnRow.addView(loginBtn);
        card.addView(btnRow);
        setContentView(root);

        testBtn.setOnClickListener(v -> {
            String u = userEt.getText().toString().trim();
            String p = passEt.getText().toString();
            if (u.isEmpty() || p.isEmpty()) { toast("請輸入帳號和密碼"); return; }
            setBusy(card, true);
            io.execute(() -> {
                try {
                    int count = MailClient.fetchUidls(u, p).size();
                    main.post(() -> { setBusy(card, false); toast("連線成功，收件匣共 " + count + " 封"); });
                } catch (Exception e) {
                    main.post(() -> { setBusy(card, false); toast("連線失敗：" + msg(e)); });
                }
            });
        });
        loginBtn.setOnClickListener(v -> {
            String u = userEt.getText().toString().trim();
            String p = passEt.getText().toString();
            if (u.isEmpty() || p.isEmpty()) {
                toast("請輸入帳號和密碼");
                return;
            }
            setBusy(card, true);
            loginBtn.setEnabled(false);
            io.execute(() -> {
                try {
                    // Verify credentials against the real server before saving.
                    MailClient.fetchUidls(u, p);
                    CredStore.save(this, u, p);
                    main.post(() -> {
                        username = u;
                        password = p;
                        PollJobService.schedule(this);
                        requestNotificationPermission();
                        showInbox(true);
                    });
                } catch (Exception e) {
                    main.post(() -> showLogin("登入失敗：" + msg(e)));
                }
            });
        });
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    // ---------- inbox ----------
    private void showInbox(boolean refresh) {
        LinearLayout root = column();
        Button refreshBtn = button("重新整理");
        Button composeBtn = button("寫信");
        Button logoutBtn = button("登出");
        root.addView(header("收件匣", refreshBtn, composeBtn, logoutBtn));
        root.addView(text(fromEmail() + " · 直連 otogarment.com", 13, MUTED, false));
        addProgress(root);
        TextView status = text("", 13, MUTED, false);
        root.addView(status);
        ListView list = new ListView(this);
        list.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(list);
        setContentView(root);

        InboxAdapter adapter = new InboxAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, pos, id) -> openDetail(inbox.get(pos)));
        refreshBtn.setOnClickListener(v -> loadInbox(root, status, adapter));
        composeBtn.setOnClickListener(v -> showCompose("", "", ""));
        logoutBtn.setOnClickListener(v -> {
            CredStore.clear(this);
            PollJobService.cancel(this);
            username = "";
            password = "";
            inbox = new ArrayList<>();
            showLogin("");
        });
        if (refresh || inbox.isEmpty()) {
            loadInbox(root, status, adapter);
        } else {
            status.setText("共顯示最新 " + inbox.size() + " 封");
        }
    }

    private void loadInbox(LinearLayout root, TextView status, InboxAdapter adapter) {
        setBusy(root, true);
        status.setText("收信中…");
        io.execute(() -> {
            try {
                List<MailClient.Summary> result = MailClient.fetchInbox(username, password, 30);
                main.post(() -> {
                    inbox = result;
                    adapter.notifyDataSetChanged();
                    setBusy(root, false);
                    status.setText("共顯示最新 " + inbox.size() + " 封");
                });
            } catch (Exception e) {
                main.post(() -> {
                    setBusy(root, false);
                    status.setText("收信失敗：" + msg(e));
                });
            }
        });
    }

    private final class InboxAdapter extends BaseAdapter {
        @Override public int getCount() { return inbox.size(); }
        @Override public Object getItem(int pos) { return inbox.get(pos); }
        @Override public long getItemId(int pos) { return pos; }
        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            MailClient.Summary s = inbox.get(pos);
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(8), dp(10), dp(8), dp(10));
            row.addView(text(s.from.isEmpty() ? "(未知寄件者)" : s.from, 15, INK, true));
            row.addView(text(s.subject + (s.hasAttachment ? "  [附件]" : ""), 15, INK, false));
            String meta = shortDate(s.date);
            if (!s.snippet.isEmpty()) meta = meta + " · " + s.snippet;
            TextView metaTv = text(meta, 13, MUTED, false);
            metaTv.setMaxLines(2);
            row.addView(metaTv);
            return row;
        }
    }

    private String shortDate(String date) {
        if (date == null) return "";
        // e.g. "Wed, 24 Dec 2026 17:00:00 +0800" -> "24 Dec 17:00"
        Matcher m = Pattern.compile("(\\d{1,2} \\w{3}) \\d{4} (\\d{2}:\\d{2})").matcher(date);
        return m.find() ? m.group(1) + " " + m.group(2) : date;
    }

    // ---------- detail ----------
    private void openDetail(MailClient.Summary summary) {
        LinearLayout root = column();
        Button backBtn = button("返回");
        Button replyBtn = button("回覆");
        root.addView(header("郵件", backBtn, replyBtn));
        addProgress(root);
        TextView status = text("讀取中…", 14, MUTED, false);
        root.addView(status);
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(scroll);
        setContentView(root);
        backBtn.setOnClickListener(v -> showInbox(false));
        setBusy(root, true);
        io.execute(() -> {
            try {
                MailClient.Detail d = MailClient.fetchDetail(username, password, summary.uid, summary.msgNum);
                main.post(() -> {
                    setBusy(root, false);
                    status.setVisibility(View.GONE);
                    content.addView(text(d.summary.subject, 19, INK, true));
                    content.addView(text("寄件者：" + d.summary.from, 14, MUTED, false));
                    if (!d.to.isEmpty()) content.addView(text("收件者：" + d.to, 14, MUTED, false));
                    if (!d.cc.isEmpty()) content.addView(text("副本：" + d.cc, 14, MUTED, false));
                    content.addView(text(d.summary.date, 13, MUTED, false));
                    for (MailClient.Attachment att : d.attachments) {
                        Button attBtn = button("下載附件：" + att.name
                                + " (" + Math.max(1, att.data.length / 1024) + " KB)");
                        attBtn.setOnClickListener(v -> saveAttachment(att));
                        content.addView(attBtn);
                    }
                    String body = !d.bodyText.isEmpty() ? d.bodyText
                            : MailClient.stripHtml(d.bodyHtml);
                    TextView bodyTv = text(body.isEmpty() ? "(無內文)" : body, 16, INK, false);
                    bodyTv.setTextIsSelectable(true);
                    bodyTv.setPadding(0, dp(12), 0, dp(24));
                    content.addView(bodyTv);
                    replyBtn.setOnClickListener(v -> {
                        String addr = extractEmail(d.summary.from);
                        String subj = d.summary.subject.startsWith("Re:")
                                ? d.summary.subject : "Re: " + d.summary.subject;
                        showCompose(addr, subj, "\n\n----- 原信 -----\n" + body);
                    });
                });
            } catch (Exception e) {
                main.post(() -> {
                    setBusy(root, false);
                    status.setText("讀取失敗：" + msg(e));
                });
            }
        });
    }

    private String extractEmail(String from) {
        Matcher m = Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+").matcher(from == null ? "" : from);
        return m.find() ? m.group(0) : "";
    }

    private void saveAttachment(MailClient.Attachment att) {
        io.execute(() -> {
            try {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, att.name);
                values.put(MediaStore.Downloads.MIME_TYPE, att.type);
                values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new Exception("無法建立下載檔案");
                try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                    if (os == null) throw new Exception("無法寫入下載檔案");
                    os.write(att.data);
                }
                main.post(() -> toast("附件已存到「下載」：" + att.name));
            } catch (Exception e) {
                main.post(() -> toast("附件下載失敗：" + msg(e)));
            }
        });
    }

    // ---------- compose ----------
    private void showCompose(String to, String subject, String body) {
        LinearLayout root = column();
        Button backBtn = button("返回");
        Button sendBtn = button("寄出");
        root.addView(header("寫信", backBtn, sendBtn));
        root.addView(text("寄件者：" + fromEmail(), 13, MUTED, false));
        addProgress(root);
        EditText toEt = input("收件者（多位用逗號分隔）", false);
        toEt.setText(to);
        EditText ccEt = input("副本（可留空）", false);
        EditText subjEt = input("主旨", false);
        subjEt.setText(subject);
        EditText bodyEt = input("內容", false);
        bodyEt.setSingleLine(false);
        bodyEt.setMinLines(10);
        bodyEt.setGravity(Gravity.TOP);
        bodyEt.setText(body);
        root.addView(toEt);
        root.addView(ccEt);
        root.addView(subjEt);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(bodyEt);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(scroll);
        setContentView(root);
        backBtn.setOnClickListener(v -> showInbox(false));
        sendBtn.setOnClickListener(v -> {
            List<String> toList = splitAddresses(toEt.getText().toString());
            List<String> ccList = splitAddresses(ccEt.getText().toString());
            if (toList.isEmpty()) {
                toast("請填收件者");
                return;
            }
            setBusy(root, true);
            sendBtn.setEnabled(false);
            io.execute(() -> {
                try {
                    String accepted = MailClient.send(username, password, fromEmail(), toList, ccList,
                            subjEt.getText().toString(), bodyEt.getText().toString());
                    main.post(() -> {
                        toast("伺服器已接受：" + accepted);
                        showInbox(false);
                    });
                } catch (Exception e) {
                    main.post(() -> {
                        setBusy(root, false);
                        sendBtn.setEnabled(true);
                        toast("寄送失敗：" + msg(e));
                    });
                }
            });
        });
    }

    private List<String> splitAddresses(String raw) {
        List<String> list = new ArrayList<>();
        for (String part : raw.split("[,;\\s]+")) {
            String addr = extractEmail(part.trim());
            if (!addr.isEmpty()) list.add(addr);
            else if (part.trim().contains("@")) list.add(part.trim());
        }
        return list;
    }

    private String msg(Exception e) {
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    @Override
    public void onBackPressed() {
        // Simple navigation: back goes to inbox if logged in, else exits.
        if (!username.isEmpty()) {
            showInbox(false);
        } else {
            super.onBackPressed();
        }
    }
}
