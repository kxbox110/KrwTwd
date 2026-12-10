package tw.funfun.krwtwd;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.Button;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    /** 臺灣銀行當日牌告匯率 CSV */
    private static final String CSV_URL = "https://rate.bot.com.tw/xrt/flcsv/0/day";

    private static final String PREFS = "rates";
    private static final String KEY_BUY = "cash_buy";
    private static final String KEY_SELL = "cash_sell";
    private static final String KEY_TIME = "quote_time";

    private EditText etKrw;
    private EditText etTwd;
    private TextView tvRate;
    private TextView tvStatus;
    private RadioGroup rgType;
    private Button btnRefresh;

    /** 1 韓元 = ? 台幣 */
    private double cashBuy = 0;
    private double cashSell = 0;
    private String quoteTime = "";

    /** 程式自己改欄位時設為 true，避免兩個欄位互相無限觸發 */
    private boolean updating = false;
    /** 使用者最後輸入的欄位：true = 韓幣，false = 台幣 */
    private boolean lastEditedKrw = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        etKrw = findViewById(R.id.etKrw);
        etTwd = findViewById(R.id.etTwd);
        tvRate = findViewById(R.id.tvRate);
        tvStatus = findViewById(R.id.tvStatus);
        rgType = findViewById(R.id.rgType);
        btnRefresh = findViewById(R.id.btnRefresh);

        // 先載入上次成功取得的匯率（沒網路時也能用）
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        cashBuy = Double.longBitsToDouble(sp.getLong(KEY_BUY, Double.doubleToLongBits(0)));
        cashSell = Double.longBitsToDouble(sp.getLong(KEY_SELL, Double.doubleToLongBits(0)));
        quoteTime = sp.getString(KEY_TIME, "");
        if (cashBuy > 0 && cashSell > 0) {
            showRate();
            tvStatus.setText("上次牌告時間：" + quoteTime);
        }

        etKrw.addTextChangedListener(new SimpleWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                if (updating) return;
                lastEditedKrw = true;
                convertFromKrw();
            }
        });

        etTwd.addTextChangedListener(new SimpleWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                if (updating) return;
                lastEditedKrw = false;
                convertFromTwd();
            }
        });

        rgType.setOnCheckedChangeListener((group, checkedId) -> recalc());
        btnRefresh.setOnClickListener(v -> fetchRate());

        fetchRate();
    }

    // ---------- 換算 ----------

    private double currentRate() {
        return rgType.getCheckedRadioButtonId() == R.id.rbBuy ? cashBuy : cashSell;
    }

    private void recalc() {
        if (lastEditedKrw) convertFromKrw(); else convertFromTwd();
    }

    private void convertFromKrw() {
        double rate = currentRate();
        if (rate <= 0) return;
        Double krw = parse(etKrw.getText().toString());
        setTextSafely(etTwd, krw == null ? "" : format(krw * rate, 2));
    }

    private void convertFromTwd() {
        double rate = currentRate();
        if (rate <= 0) return;
        Double twd = parse(etTwd.getText().toString());
        setTextSafely(etKrw, twd == null ? "" : format(twd / rate, 0));
    }

    private void setTextSafely(EditText et, String text) {
        updating = true;
        try {
            et.setText(text);
        } finally {
            updating = false;
        }
    }

    private static Double parse(String s) {
        s = s.replace(",", "").trim();
        if (s.isEmpty() || s.equals(".")) return null;
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String format(double v, int decimals) {
        return BigDecimal.valueOf(v)
                .setScale(decimals, RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString();
    }

    private void showRate() {
        tvRate.setText("1 韓元 ＝ 現金買入 " + cashBuy + " ／ 現金賣出 " + cashSell + " 台幣\n"
                + "1 台幣 ≈ " + format(1 / cashSell, 2) + " 韓元（以賣出價計）");
    }

    // ---------- 取得匯率 ----------

    private void fetchRate() {
        btnRefresh.setEnabled(false);
        tvStatus.setText("正在向臺灣銀行取得最新匯率…");

        new Thread(() -> {
            try {
                double[] result = new double[2];
                String time = download(result);
                runOnUiThread(() -> {
                    cashBuy = result[0];
                    cashSell = result[1];
                    quoteTime = time;
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putLong(KEY_BUY, Double.doubleToLongBits(cashBuy))
                            .putLong(KEY_SELL, Double.doubleToLongBits(cashSell))
                            .putString(KEY_TIME, quoteTime)
                            .apply();
                    showRate();
                    tvStatus.setText("臺灣銀行牌告時間：" + quoteTime);
                    btnRefresh.setEnabled(true);
                    recalc();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (cashBuy > 0 && cashSell > 0) {
                        tvStatus.setText("更新失敗（" + e.getMessage() + "），暫用上次匯率：" + quoteTime);
                    } else {
                        tvStatus.setText("取得匯率失敗：" + e.getMessage() + "\n請確認網路後按「重新取得匯率」。");
                    }
                    btnRefresh.setEnabled(true);
                });
            }
        }).start();
    }

    /**
     * 下載 CSV，把 KRW 的現金買入／賣出寫進 out[0] / out[1]，回傳牌告時間字串。
     * KRW 那一列格式：KRW,本行買入,現金,即期,遠期…,本行賣出,現金,即期,遠期…
     */
    private static String download(double[] out) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(CSV_URL).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) KrwTwd/1.0");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);

            String disposition = c.getHeaderField("Content-Disposition");
            String krwLine = null;
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    line = line.replace("﻿", "").trim();
                    if (line.startsWith("KRW")) {
                        krwLine = line;
                        break;
                    }
                }
            }
            if (krwLine == null) throw new IOException("找不到韓幣資料");

            String[] t = krwLine.split(",", -1);
            int buyIdx = -1, sellIdx = -1;
            for (int i = 0; i < t.length; i++) {
                String v = t[i].trim();
                if (v.equals("本行買入")) buyIdx = i;
                else if (v.equals("本行賣出")) sellIdx = i;
            }
            if (buyIdx < 0 || sellIdx < 0 || buyIdx + 1 >= t.length || sellIdx + 1 >= t.length) {
                throw new IOException("資料格式改變");
            }
            out[0] = Double.parseDouble(t[buyIdx + 1].trim());
            out[1] = Double.parseDouble(t[sellIdx + 1].trim());
            if (out[0] <= 0 || out[1] <= 0) throw new IOException("匯率數值異常");

            // 檔名通常像 ExchangeRate@202612051600.csv，從中取出牌告時間
            if (disposition != null) {
                Matcher m = Pattern.compile("(\\d{12})").matcher(disposition);
                if (m.find()) {
                    String d = m.group(1);
                    return d.substring(0, 4) + "/" + d.substring(4, 6) + "/" + d.substring(6, 8)
                            + " " + d.substring(8, 10) + ":" + d.substring(10, 12);
                }
            }
            return new SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.TAIWAN).format(new Date())
                    + "（取得時間）";
        } finally {
            c.disconnect();
        }
    }

    /** 只需要 afterTextChanged 的簡化 TextWatcher */
    private abstract static class SimpleWatcher implements TextWatcher {
        @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) { }
        @Override public void onTextChanged(CharSequence s, int st, int b, int c) { }
    }
}
