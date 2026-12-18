package com.example.krwtwd;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.RoundingMode;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 韓幣 (KRW) <-> 台幣 (TWD) 換算。
 * 匯率取自台灣銀行牌告，只在程式開啟時抓取，只存在記憶體中（不寫入任何檔案），程式結束即消失。
 */
public class MainActivity extends Activity {

    private static final String CSV_URL = "https://rate.bot.com.tw/xrt/flcsv/0/day";
    private static final String PAGE_URL = "https://rate.bot.com.tw/xrt?Lang=zh-TW";

    // rates[] = {現金買入, 現金賣出, 即期買入, 即期賣出}
    // 出國旅遊換韓幣現鈔 = 銀行賣出韓幣給你 -> 固定使用「現金賣出」
    private static final int RATE_CASH_SELL = 1;

    private static final String EXTRACT_JS =
            "(function(){"
            + "var rows=document.querySelectorAll('table tbody tr');"
            + "for(var i=0;i<rows.length;i++){"
            + "var tr=rows[i];"
            + "if((tr.textContent||'').indexOf('KRW')<0)continue;"
            + "var tds=tr.querySelectorAll('td');"
            + "var cb=0,cs=0,sb=0,ss=0,nums=[];"
            + "for(var j=0;j<tds.length;j++){"
            + "var t=(tds[j].textContent||'').replace(/\\s+/g,'');"
            + "var k=tds[j].getAttribute('data-table')||'';"
            + "var ok=/^[0-9]*\\.?[0-9]+$/.test(t);"
            + "if(ok)nums.push(t);"
            + "if(k.indexOf('現金')>=0&&k.indexOf('買入')>=0)cb=ok?t:0;"
            + "else if(k.indexOf('現金')>=0&&k.indexOf('賣出')>=0)cs=ok?t:0;"
            + "else if(k.indexOf('即期')>=0&&k.indexOf('買入')>=0)sb=ok?t:0;"
            + "else if(k.indexOf('即期')>=0&&k.indexOf('賣出')>=0)ss=ok?t:0;"
            + "}"
            + "if(cb==0&&cs==0&&sb==0&&ss==0&&nums.length>=4){cb=nums[0];cs=nums[1];sb=nums[2];ss=nums[3];}"
            + "return cb+','+cs+','+sb+','+ss;"
            + "}"
            + "return null;"
            + "})()";

    // 歷史匯率頁（最近一個月，每天一列）；今天抓不到牌價時，改用「前一天的收盤牌價」
    private static final String HIST_URL = "https://rate.bot.com.tw/xrt/quote/ltm/KRW?Lang=zh-TW";
    private static final String HIST_JS =
            "(function(today){"
            + "var rows=document.querySelectorAll('table tbody tr');"
            + "for(var i=0;i<rows.length;i++){"
            + "var tds=rows[i].querySelectorAll('td');"
            + "if(tds.length<6)continue;"
            + "var d=(tds[0].textContent||'').replace(/\\s+/g,'');"
            + "if(!/^\\d{4}\\/\\d{2}\\/\\d{2}$/.test(d)||d>=today)continue;"
            + "var v=[];"
            + "for(var j=2;j<6;j++){var t=(tds[j].textContent||'').replace(/\\s+/g,'');"
            + "v.push(/^[0-9]*\\.?[0-9]+$/.test(t)?t:0);}"
            + "if(!(parseFloat(v[1])>0))continue;"
            + "return d+','+v.join(',');"
            + "}"
            + "return null;"
            + "})('TODAY')";

    private final Handler handler = new Handler(Looper.getMainLooper());

    // 只放在記憶體
    private double[] rates = null;
    private String rateTime = "";
    private String rateDate = null; // null = 今天的牌價；否則是前一天收盤牌價的日期 yyyy/MM/dd

    private int fetchGen = 0;
    private boolean destroyed = false;
    private boolean updating = false;
    private int lastEdited = 0; // 0 = 韓幣欄, 1 = 台幣欄

    private FrameLayout root;
    private EditText krwEdit;
    private EditText twdEdit;
    private TextView statusView;
    private TextView detailView;
    private Button refreshBtn;
    private WebView webView;

    private final DecimalFormat twdFmt;
    private final DecimalFormat krwFmt;

    public MainActivity() {
        DecimalFormatSymbols sym = new DecimalFormatSymbols(Locale.US);
        twdFmt = new DecimalFormat("0.##", sym);
        twdFmt.setRoundingMode(RoundingMode.HALF_UP);
        krwFmt = new DecimalFormat("0", sym);
        krwFmt.setRoundingMode(RoundingMode.HALF_UP);
    }

    // ---------------------------------------------------------------- UI

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    private GradientDrawable card(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#F2F5F9"));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), dp(14), dp(12), dp(24));
        scroll.addView(col, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 標題：韓國國旗 ⇄ 台灣國旗
        LinearLayout title = new LinearLayout(this);
        title.setOrientation(LinearLayout.HORIZONTAL);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.addView(new FlagView(this, FlagView.KOREA), new LinearLayout.LayoutParams(dp(42), dp(28)));
        TextView arrows = new TextView(this);
        arrows.setText("⇄");
        arrows.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        arrows.setTypeface(Typeface.DEFAULT_BOLD);
        arrows.setTextColor(Color.parseColor("#1B2A41"));
        arrows.setPadding(dp(10), 0, dp(10), 0);
        title.addView(arrows);
        title.addView(new FlagView(this, FlagView.TAIWAN), new LinearLayout.LayoutParams(dp(42), dp(28)));
        col.addView(title);

        TextView sub = new TextView(this);
        sub.setText("匯率參考：台灣銀行牌告匯率");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sub.setTextColor(Color.parseColor("#6B7A90"));
        sub.setPadding(0, dp(2), 0, dp(4));
        col.addView(sub);

        // 狀態
        statusView = new TextView(this);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        statusView.setTypeface(Typeface.DEFAULT_BOLD);
        statusView.setPadding(dp(14), dp(12), dp(14), dp(4));
        LinearLayout statusBox = new LinearLayout(this);
        statusBox.setOrientation(LinearLayout.VERTICAL);
        statusBox.setBackground(card(Color.WHITE, 14));
        statusBox.addView(statusView);
        detailView = new TextView(this);
        detailView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        detailView.setTextColor(Color.parseColor("#6B7A90"));
        detailView.setPadding(dp(14), 0, dp(14), dp(12));
        statusBox.addView(detailView);
        LinearLayout.LayoutParams sbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbp.topMargin = dp(12);

        // 輸入欄放在最上面，鍵盤升起時才不會被擋住；匯率資訊與按鈕放在欄位下方
        // 韓幣
        krwEdit = addField(col, "KRW", KRW_NAMES, KRW_VALUES, 0);
        // 台幣
        twdEdit = addField(col, "TWD", TWD_NAMES, TWD_VALUES, 1);

        col.addView(statusBox, sbp);

        refreshBtn = new Button(this);
        refreshBtn.setText("重新取得匯率");
        refreshBtn.setAllCaps(false);
        refreshBtn.setTextColor(Color.WHITE);
        refreshBtn.setBackground(card(Color.parseColor("#2563EB"), 12));
        LinearLayout.LayoutParams rbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        rbp.topMargin = dp(20);
        col.addView(refreshBtn, rbp);

        // 底部：作者資訊（空白區把它推到畫面最下方）
        col.addView(new View(this), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        TextView author = new TextView(this);
        author.setText("BY 李侑錟 arvinbox@yahoo.com.tw");
        author.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        author.setTextColor(Color.parseColor("#6B7A90"));
        author.setGravity(Gravity.CENTER_HORIZONTAL);
        author.setPadding(0, dp(24), 0, dp(4));
        col.addView(author, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        krwEdit.addTextChangedListener(new SimpleWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                if (updating) return;
                lastEdited = 0;
                convert();
            }
        });
        twdEdit.addTextChangedListener(new SimpleWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                if (updating) return;
                lastEdited = 1;
                convert();
            }
        });
        refreshBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadRates();
            }
        });

        // 程式一開啟就抓取匯率
        loadRates();
    }

    // 韓幣常用金額 / 台幣常用金額（按鈕）
    private static final String[] KRW_NAMES = {"1萬", "2萬", "3萬", "5萬", "10萬", "20萬", "30萬", "50萬"};
    private static final long[] KRW_VALUES = {10000, 20000, 30000, 50000, 100000, 200000, 300000, 500000};
    private static final String[] TWD_NAMES = {"1千", "2千", "3千", "5千", "1萬", "2萬", "3萬", "5萬"};
    private static final long[] TWD_VALUES = {1000, 2000, 3000, 5000, 10000, 20000, 30000, 50000};

    /** which: 0 = 韓幣欄, 1 = 台幣欄。標籤與輸入框放同一行，下面是常用金額按鈕。 */
    private EditText addField(LinearLayout parent, String label, String[] names,
                              final long[] values, final int which) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackground(card(Color.WHITE, 14));
        box.setPadding(dp(12), dp(8), dp(8), dp(8));

        // 左半邊：標籤 + 輸入框（靠左）
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        // 國旗圖示 + 幣別代碼（KRW / TWD）
        LinearLayout labelRow = new LinearLayout(this);
        labelRow.setOrientation(LinearLayout.HORIZONTAL);
        labelRow.setGravity(Gravity.CENTER_VERTICAL);
        labelRow.addView(new FlagView(this, which == 0 ? FlagView.KOREA : FlagView.TAIWAN),
                new LinearLayout.LayoutParams(dp(36), dp(24)));
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(Color.parseColor("#6B7A90"));
        tv.setPadding(dp(8), 0, 0, 0);
        labelRow.addView(tv);
        left.addView(labelRow);

        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        et.setTextColor(Color.parseColor("#1B2A41"));
        et.setHint("0");
        et.setSingleLine(true);
        et.setFilters(new InputFilter[]{new InputFilter.LengthFilter(15)});
        left.addView(et, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 右半邊：常用金額按鈕，2 欄 x 4 列
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        box.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f));

        for (int start = 0; start < names.length; start += 2) {
            LinearLayout br = new LinearLayout(this);
            br.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = start; i < Math.min(start + 2, names.length); i++) {
                final long value = values[i];
                Button b = new Button(this);
                b.setText(names[i]);
                b.setAllCaps(false);
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                b.setTextColor(Color.parseColor("#1D4ED8"));
                b.setBackground(card(Color.parseColor("#E8F0FE"), 10));
                b.setMinWidth(0);
                b.setMinHeight(0);
                b.setMinimumWidth(0);
                b.setMinimumHeight(0);
                b.setPadding(0, 0, 0, 0);
                b.setStateListAnimator(null);
                b.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        lastEdited = which;
                        et.setText(String.valueOf(value)); // 貼到欄位並自動換算另一欄
                        et.setSelection(et.getText().length());
                    }
                });
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(38), 1f);
                blp.setMargins(dp(3), dp(3), dp(3), dp(3));
                br.addView(b, blp);
            }
            right.addView(br);
        }

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        parent.addView(box, lp);
        return et;
    }

    /** 用程式畫出國旗（不需要圖檔）。比例 3:2。 */
    private static class FlagView extends View {
        static final int KOREA = 0;
        static final int TAIWAN = 1;
        private final int type;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();

        FlagView(Context ctx, int type) {
            super(ctx);
            this.type = type;
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float rad = h * 0.14f;
            clip.reset();
            clip.addRoundRect(new RectF(0, 0, w, h), rad, rad, Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            if (type == TAIWAN) drawTaiwan(c, w, h);
            else drawKorea(c, w, h);
            c.restore();
            // 細邊框（白底的韓國國旗才看得出邊界）
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, h * 0.04f));
            p.setColor(0x44000000);
            c.drawRoundRect(new RectF(0.5f, 0.5f, w - 0.5f, h - 0.5f), rad, rad, p);
            p.setStyle(Paint.Style.FILL);
        }

        private void drawTaiwan(Canvas c, float w, float h) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFFE0000);
            c.drawRect(0, 0, w, h, p);
            p.setColor(0xFF000095);
            c.drawRect(0, 0, w / 2f, h / 2f, p);
            float cx = w / 4f, cy = h / 4f, r = h / 4f * 0.82f;
            Path star = new Path();
            for (int i = 0; i < 24; i++) {
                double a = Math.toRadians(i * 15 - 90);
                float rr = (i % 2 == 0) ? r : r * 0.72f;
                float x = cx + (float) (rr * Math.cos(a));
                float y = cy + (float) (rr * Math.sin(a));
                if (i == 0) star.moveTo(x, y);
                else star.lineTo(x, y);
            }
            star.close();
            p.setColor(Color.WHITE);
            c.drawPath(star, p);
            p.setColor(0xFF000095);
            c.drawCircle(cx, cy, r * 0.62f, p);
            p.setColor(Color.WHITE);
            c.drawCircle(cx, cy, r * 0.5f, p);
        }

        private void drawKorea(Canvas c, float w, float h) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.WHITE);
            c.drawRect(0, 0, w, h, p);
            float cx = w / 2f, cy = h / 2f, r = h / 4f;
            // 太極：紅在上、藍在下，整個轉向左上（朝向「乾」卦）
            c.save();
            c.rotate(-56.3f, cx, cy);
            RectF oval = new RectF(cx - r, cy - r, cx + r, cy + r);
            p.setColor(0xFFCD2E3A);
            c.drawArc(oval, 180, 180, true, p);
            p.setColor(0xFF0047A0);
            c.drawArc(oval, 0, 180, true, p);
            p.setColor(0xFFCD2E3A);
            c.drawCircle(cx - r / 2f, cy, r / 2f, p);
            p.setColor(0xFF0047A0);
            c.drawCircle(cx + r / 2f, cy, r / 2f, p);
            c.restore();
            // 四個角落的卦：乾(左上) 坎(右上) 離(左下) 坤(右下)
            float u = h / 2f;
            p.setColor(Color.BLACK);
            trigram(c, cx, cy, -w, -h, u, new boolean[]{false, false, false});
            trigram(c, cx, cy, w, -h, u, new boolean[]{true, false, true});
            trigram(c, cx, cy, -w, h, u, new boolean[]{false, true, false});
            trigram(c, cx, cy, w, h, u, new boolean[]{true, true, true});
        }

        /** 畫一個卦：三條線(實線或中間斷開)，線條垂直於「中心→角落」的方向。 */
        private void trigram(Canvas c, float cx, float cy, float dx, float dy, float u,
                             boolean[] broken) {
            float len = 0.6f * u, th = 0.1f * u, gap = 0.055f * u, dist = 1.1f * u;
            double norm = Math.sqrt(dx * dx + dy * dy);
            float ux = (float) (dx / norm), uy = (float) (dy / norm);
            float ang = (float) Math.toDegrees(Math.atan2(-ux, uy));
            c.save();
            c.translate(cx + ux * dist, cy + uy * dist);
            c.rotate(ang);
            float mid = len * 0.22f;
            for (int k = 0; k < 3; k++) {
                float y = (k - 1) * (th + gap);
                if (broken[k]) {
                    c.drawRect(-len / 2f, y - th / 2f, -mid / 2f, y + th / 2f, p);
                    c.drawRect(mid / 2f, y - th / 2f, len / 2f, y + th / 2f, p);
                } else {
                    c.drawRect(-len / 2f, y - th / 2f, len / 2f, y + th / 2f, p);
                }
            }
            c.restore();
        }
    }

    private abstract static class SimpleWatcher implements TextWatcher {
        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
        }
    }

    // ---------------------------------------------------------------- 換算

    private double currentRate() {
        if (rates == null) return 0;
        return rates[RATE_CASH_SELL];
    }

    private static Double parse(CharSequence cs) {
        String s = cs.toString().replace(",", "").trim();
        if (s.isEmpty() || s.equals(".")) return null;
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void convert() {
        double r = currentRate();
        if (r <= 0) return;
        updating = true;
        try {
            if (lastEdited == 0) {
                Double v = parse(krwEdit.getText());
                twdEdit.setText(v == null ? "" : twdFmt.format(v * r));
            } else {
                Double v = parse(twdEdit.getText());
                krwEdit.setText(v == null ? "" : krwFmt.format(v / r));
            }
        } finally {
            updating = false;
        }
    }

    // ---------------------------------------------------------------- 狀態顯示

    private void showRateStatus() {
        if (rates == null) return;
        statusView.setText("1 KRW = " + trimRate(currentRate()) + " TWD");
        if (rateDate == null) {
            statusView.setTextColor(Color.parseColor("#0F766E"));
            detailView.setText("台灣銀行 現金賣出牌價　" + rateTime);
        } else {
            statusView.setTextColor(Color.parseColor("#B45309"));
            detailView.setText("今天的牌價抓不到，改用前一天（" + rateDate
                    + "）收盤的台灣銀行現金賣出牌價");
        }
    }

    private static String todayTaipei() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy/MM/dd", Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Taipei"));
        return f.format(new Date());
    }

    private static String trimRate(double v) {
        String s = String.format(Locale.US, "%.5f", v);
        if (s.indexOf('.') >= 0) {
            s = s.replaceAll("0+$", "");
            if (s.endsWith(".")) s = s + "0";
        }
        return s;
    }

    private void setLoading() {
        statusView.setTextColor(Color.parseColor("#B45309"));
        statusView.setText("正在取得台灣銀行牌告匯率…");
        detailView.setText("");
        refreshBtn.setEnabled(false);
        refreshBtn.setAlpha(0.5f);
    }

    private void setFailed() {
        rates = null;
        statusView.setTextColor(Color.parseColor("#B91C1C"));
        statusView.setText("無法取得匯率");
        detailView.setText("請確認手機已連上網路，再按下方「重新取得匯率」。");
        refreshBtn.setEnabled(true);
        refreshBtn.setAlpha(1f);
    }

    private void onRates(double[] r, String histDate) {
        removeWebView();
        rates = r;
        rateDate = histDate;
        rateTime = new SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.TAIWAN).format(new Date());
        refreshBtn.setEnabled(true);
        refreshBtn.setAlpha(1f);
        showRateStatus();
        convert();
    }

    // ---------------------------------------------------------------- 取得匯率

    private void loadRates() {
        final int gen = ++fetchGen;
        removeWebView();
        setLoading();
        new Thread(new Runnable() {
            @Override
            public void run() {
                double[] r = null;
                try {
                    r = fetchPage(); // 方法一：牌告網頁
                } catch (Exception ignored) {
                }
                if (r == null) {
                    try {
                        r = fetchCsv(); // 方法二：牌告 CSV
                    } catch (Exception ignored) {
                    }
                }
                final double[] fr = r;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed || gen != fetchGen) return;
                        if (fr != null) onRates(fr, null);
                        else fetchViaWebView(gen, false);
                    }
                });
            }
        }).start();
    }

    /** 今天的牌價怎麼都抓不到時：改抓前一天的收盤牌價（先直接讀網頁，不行再用內建瀏覽器）。 */
    private void fetchYesterday(final int gen) {
        if (destroyed || gen != fetchGen) return;
        statusView.setTextColor(Color.parseColor("#B45309"));
        statusView.setText("抓不到今天的牌價，改取前一天收盤牌價…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                Object[] h = null;
                try {
                    h = fetchHistoryPage();
                } catch (Exception ignored) {
                }
                final Object[] fh = h;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed || gen != fetchGen) return;
                        if (fh != null) onRates((double[]) fh[1], (String) fh[0]);
                        else fetchViaWebView(gen, true);
                    }
                });
            }
        }).start();
    }

    /** 讀歷史匯率頁，回傳 {日期, 匯率陣列}：日期早於今天(台北時間)的第一列。 */
    private Object[] fetchHistoryPage() throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(HIST_URL).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", "KRW-TWD-Converter/1.0 (Android)");
            c.setRequestProperty("Accept-Language", "zh-TW");
            if (c.getResponseCode() != 200) return null;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > 3 * 1024 * 1024) return null;
            }
            String html = new String(bos.toByteArray(), "UTF-8");
            if (html.contains("Challenge Validation")) return null;
            String today = todayTaipei();
            java.util.regex.Matcher rowM = java.util.regex.Pattern
                    .compile("<a href=[^>]*>(\\d{4}/\\d{2}/\\d{2})</a>\\s*</td>(.*?)</tr>",
                            java.util.regex.Pattern.DOTALL).matcher(html);
            while (rowM.find()) {
                String date = rowM.group(1);
                if (date.compareTo(today) >= 0) continue; // 今天(或更晚)的不算
                java.util.regex.Matcher cellM = java.util.regex.Pattern
                        .compile("<td class=\"rate-content[^>]*>\\s*([^<]*?)\\s*</td>")
                        .matcher(rowM.group(2));
                double[] r = new double[4];
                int i = 0;
                while (i < 4 && cellM.find()) r[i++] = num(cellM.group(1));
                if (i == 4 && valid(r)) return new Object[]{date, r};
            }
            return null;
        } finally {
            c.disconnect();
        }
    }

    /** 方法一：直接讀台灣銀行牌告網頁，取出韓元(KRW)那一列的四個 data-table 欄位。 */
    private double[] fetchPage() throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(PAGE_URL).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", "KRW-TWD-Converter/1.0 (Android)");
            c.setRequestProperty("Accept-Language", "zh-TW");
            if (c.getResponseCode() != 200) return null;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > 3 * 1024 * 1024) return null;
            }
            String html = new String(bos.toByteArray(), "UTF-8");
            if (html.contains("Challenge Validation")) return null; // 驗證頁
            int k = html.indexOf("(KRW)");
            if (k < 0) return null;
            int start = html.lastIndexOf("<tr", k);
            int end = html.indexOf("</tr>", k);
            if (start < 0 || end < 0) return null;
            String row = html.substring(start, end);
            double[] r = new double[]{
                    cell(row, "本行現金買入"), cell(row, "本行現金賣出"),
                    cell(row, "本行即期買入"), cell(row, "本行即期賣出")};
            return valid(r) ? r : null;
        } finally {
            c.disconnect();
        }
    }

    /** 取出 data-table="key" 的第一個儲存格數字；「-」或找不到回傳 0。 */
    private static double cell(String row, String key) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("data-table=\"" + key + "\"[^>]*>\\s*([^<]*?)\\s*</td>").matcher(row);
        return m.find() ? num(m.group(1)) : 0;
    }

    /** 方法二：直接下載台灣銀行的牌告 CSV。若回來的不是 CSV（例如驗證頁）就回傳 null。 */
    private double[] fetchCsv() throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(CSV_URL).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(12000);
            c.setRequestProperty("User-Agent", "KRW-TWD-Converter/1.0 (Android)");
            if (c.getResponseCode() != 200) return null;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > 1024 * 1024) return null;
            }
            String body = new String(bos.toByteArray(), "UTF-8");
            if (body.trim().startsWith("<")) return null; // HTML = 不是 CSV
            for (String line : body.split("\r?\n")) {
                if (!line.startsWith("KRW")) continue;
                String[] f = line.split(",", -1);
                if (f.length < 14) continue;
                double[] r = new double[]{num(f[2]), num(f[12]), num(f[3]), num(f[13])};
                if (valid(r)) return r;
            }
            return null;
        } finally {
            c.disconnect();
        }
    }

    private static double num(String s) {
        try {
            return Double.parseDouble(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static boolean valid(double[] r) {
        for (double v : r) {
            if (v < 0 || v > 1) return false; // 1 韓元不可能超過 1 台幣
        }
        return r[RATE_CASH_SELL] > 0; // 一定要有「現金賣出」牌價
    }

    /** 方法三：用內建瀏覽器(WebView)像一般瀏覽器一樣開啟牌告頁面，再讀取韓元那一列。 */
    private void fetchViaWebView(final int gen, final boolean hist) {
        if (destroyed) return;
        statusView.setText(hist ? "改用內建瀏覽器載入前一天收盤牌價…" : "改用內建瀏覽器載入牌告頁…");
        final WebView wv = new WebView(this);
        webView = wv;
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        wv.setWebViewClient(new WebViewClient());
        wv.setAlpha(0f);
        root.addView(wv, new FrameLayout.LayoutParams(1, 1));
        wv.loadUrl(hist ? HIST_URL : PAGE_URL);
        final String js = hist ? HIST_JS.replace("TODAY", todayTaipei()) : EXTRACT_JS;

        final long start = SystemClock.uptimeMillis();
        final Runnable[] poll = new Runnable[1];
        poll[0] = new Runnable() {
            @Override
            public void run() {
                if (destroyed || gen != fetchGen || webView != wv) return;
                wv.evaluateJavascript(js, new android.webkit.ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String value) {
                        if (destroyed || gen != fetchGen || webView != wv) return;
                        Object[] res = parseJsResult(value, hist);
                        if (res != null) {
                            onRates((double[]) res[1], (String) res[0]);
                        } else if (SystemClock.uptimeMillis() - start > 45000) {
                            removeWebView();
                            if (hist) setFailed();
                            else fetchYesterday(gen);
                        } else {
                            handler.postDelayed(poll[0], 1500);
                        }
                    }
                });
            }
        };
        handler.postDelayed(poll[0], 2500);
    }

    /** 回傳 {日期或null, 匯率陣列}；hist=true 時 JS 結果多一個日期欄位。 */
    private static Object[] parseJsResult(String value, boolean hist) {
        if (value == null || value.equals("null")) return null;
        String[] f = value.replace("\"", "").trim().split(",");
        int o = hist ? 1 : 0;
        if (f.length != 4 + o) return null;
        double[] r = new double[]{num(f[o]), num(f[o + 1]), num(f[o + 2]), num(f[o + 3])};
        if (!valid(r)) return null;
        return new Object[]{hist ? f[0] : null, r};
    }

    private void removeWebView() {
        if (webView != null) {
            final WebView wv = webView;
            webView = null;
            handler.removeCallbacksAndMessages(null);
            try {
                root.removeView(wv);
                wv.stopLoading();
                wv.destroy();
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        fetchGen++;
        removeWebView();
        rates = null; // 程式關閉 -> 清除匯率
        super.onDestroy();
    }
}
