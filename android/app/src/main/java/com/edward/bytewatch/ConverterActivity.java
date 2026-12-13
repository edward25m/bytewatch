package com.edward.bytewatch;

import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.DateFormat;
import java.text.DecimalFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

/** Units and currencies. Each unit is stored as "how many base units it is". */
public class ConverterActivity extends ToolActivity {
    private static final String[] KINDS = {"Currency", "Length", "Weight", "Temperature", "Volume", "Area", "Speed", "Data", "Time"};
    private static final String[] MONEY = {"MWK", "USD", "ZAR", "EUR", "GBP", "ZMW", "TZS", "KES", "MZN", "BWP", "AED", "CNY", "INR"};

    private int kind = 0, from = 0, to = 1;
    private String amount = "1";
    private TextView result, others;
    private Map<String, Double> rates; // per 1 USD
    private long ratesTime;
    private boolean fetching;

    @Override protected String title() { return "Converter"; }

    @Override protected void onCreate(android.os.Bundle b) {
        loadRates();
        super.onCreate(b);
        if (rates == null || System.currentTimeMillis() - ratesTime > 12 * 3600_000L) fetchRates();
    }

    private Map<String, Double> units() {
        Map<String, Double> m = new LinkedHashMap<>();
        switch (kind) {
            case 0:
                for (String c : MONEY) if (rates == null || rates.containsKey(c)) m.put(c, rates == null ? 1.0 : 1.0 / rates.get(c));
                break;
            case 1: m.put("Metres", 1.0); m.put("Kilometres", 1000.0); m.put("Centimetres", 0.01); m.put("Millimetres", 0.001);
                m.put("Miles", 1609.344); m.put("Yards", 0.9144); m.put("Feet", 0.3048); m.put("Inches", 0.0254); break;
            case 2: m.put("Kilograms", 1.0); m.put("Grams", 0.001); m.put("Tonnes", 1000.0); m.put("Pounds (lb)", 0.45359237);
                m.put("Ounces (oz)", 0.028349523125); m.put("Stones", 6.35029318); break;
            case 3: m.put("Celsius", 1.0); m.put("Fahrenheit", 1.0); m.put("Kelvin", 1.0); break;
            case 4: m.put("Litres", 1.0); m.put("Millilitres", 0.001); m.put("Cubic metres", 1000.0); m.put("Gallons (US)", 3.785411784);
                m.put("Gallons (UK)", 4.54609); m.put("Cups (US)", 0.2365882365); m.put("Tablespoons", 0.01478676478125); m.put("Teaspoons", 0.00492892159375); break;
            case 5: m.put("Square metres", 1.0); m.put("Hectares", 10000.0); m.put("Acres", 4046.8564224); m.put("Square kilometres", 1e6);
                m.put("Square feet", 0.09290304); m.put("Square miles", 2589988.110336); break;
            case 6: m.put("km/h", 1.0); m.put("m/s", 3.6); m.put("mph", 1.609344); m.put("Knots", 1.852); break;
            case 7: m.put("Megabytes (MB)", 1.0); m.put("Kilobytes (KB)", 1.0 / 1024); m.put("Gigabytes (GB)", 1024.0); m.put("Terabytes (TB)", 1048576.0);
                m.put("Bytes", 1.0 / 1048576); m.put("Megabits (Mb)", 1.0 / 8); break;
            default: m.put("Hours", 1.0); m.put("Minutes", 1.0 / 60); m.put("Seconds", 1.0 / 3600); m.put("Days", 24.0); m.put("Weeks", 168.0);
                m.put("Months (avg)", 730.485); m.put("Years", 8765.82); break;
        }
        return m;
    }

    @Override protected void fill() {
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = Ui.hbox(this);
        for (int i = 0; i < KINDS.length; i++) {
            final int k = i;
            chips.addView(Ui.chip(this, KINDS[i], kind == i, v -> { kind = k; from = 0; to = 1; rebuild(); }), Ui.margins(Ui.lp(-2, -2), this, 0, 0, 8, 0));
        }
        hs.addView(chips);
        col.addView(hs, Ui.margins(Ui.lp(-1, -2), this, 0, 0, 0, 12));

        Map<String, Double> u = units();
        String[] names = u.keySet().toArray(new String[0]);
        if (from >= names.length) from = 0;
        if (to >= names.length) to = Math.min(1, names.length - 1);

        LinearLayout c = card();
        EditText in = new EditText(this);
        in.setText(amount);
        in.setTextSize(28);
        in.setTextColor(Ui.TEXT);
        in.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | (kind == 3 ? InputType.TYPE_NUMBER_FLAG_SIGNED : 0));
        in.setBackground(Ui.round(this, Ui.CARD2, 12));
        in.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8));
        in.setSelection(in.getText().length());
        in.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int cc) {}
            public void onTextChanged(CharSequence s, int a, int b, int cc) {}
            public void afterTextChanged(Editable s) { amount = s.toString(); calc(); }
        });
        c.addView(in);
        c.addView(spinner(names, from, i -> { from = i; calc(); }), Ui.margins(Ui.lp(-1, -2), this, 0, 8, 0, 0));
        TextView swap = Ui.bold(this, "⇅  Swap", 14, Ui.DOWN);
        swap.setPadding(Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10));
        swap.setOnClickListener(v -> { int t = from; from = to; to = t; rebuild(); });
        c.addView(swap);
        result = Ui.bold(this, "", 28, Ui.TEXT);
        c.addView(result);
        c.addView(spinner(names, to, i -> { to = i; calc(); }), Ui.margins(Ui.lp(-1, -2), this, 0, 8, 0, 0));

        LinearLayout o = card();
        heading(o, "In every unit");
        others = Ui.text(this, "", 14, Ui.MUTED);
        others.setLineSpacing(0, 1.35f);
        others.setPadding(0, Ui.dp(this, 8), 0, 0);
        o.addView(others);

        if (kind == 0) {
            LinearLayout r = card();
            heading(r, "Exchange rates");
            note(r, rates == null ? (fetching ? "Getting today's rates…" : "No rates yet. Connect to the internet and tap Refresh.")
                    : "Official rates from " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(ratesTime))
                    + ". Street (parallel market) rates for MWK can be very different.");
            button(r, fetching ? "Refreshing…" : "Refresh", false, v -> fetchRates());
        }
        calc();
    }

    private interface Pick { void picked(int i); }

    private Spinner spinner(String[] items, int sel, Pick p) {
        Spinner s = new Spinner(this);
        ArrayAdapter<String> a = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            @Override public View getView(int pos, View cv, android.view.ViewGroup parent) {
                TextView t = (TextView) super.getView(pos, cv, parent);
                t.setTextColor(Ui.TEXT);
                t.setTextSize(16);
                return t;
            }
        };
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(a);
        s.setSelection(sel);
        s.setBackground(Ui.round(this, Ui.CARD2, 12));
        s.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View v, int pos, long id) { p.picked(pos); }
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        return s;
    }

    private double convert(double v, String a, String b, Map<String, Double> u) {
        if (kind == 3) {
            double c = a.equals("Celsius") ? v : a.equals("Fahrenheit") ? (v - 32) * 5 / 9 : v - 273.15;
            return b.equals("Celsius") ? c : b.equals("Fahrenheit") ? c * 9 / 5 + 32 : c + 273.15;
        }
        return v * u.get(a) / u.get(b);
    }

    private static String fmt(double v) {
        double a = Math.abs(v);
        DecimalFormat f = new DecimalFormat(a >= 1000 ? "#,##0.##" : a >= 1 ? "#,##0.####" : a == 0 ? "0" : "0.########");
        return f.format(v);
    }

    private void calc() {
        if (result == null) return;
        Map<String, Double> u = units();
        String[] names = u.keySet().toArray(new String[0]);
        double v;
        try { v = Double.parseDouble(amount.trim().replace(",", "")); } catch (Exception e) { result.setText("—"); others.setText(""); return; }
        if (kind == 0 && rates == null) { result.setText("Rates needed"); others.setText(""); return; }
        result.setText(fmt(convert(v, names[from], names[to], u)) + (kind == 0 ? " " + names[to] : ""));
        StringBuilder sb = new StringBuilder();
        for (String n : names) if (!n.equals(names[from])) sb.append(fmt(convert(v, names[from], n, u))).append("  ").append(n).append('\n');
        others.setText(sb.toString().trim());
    }

    // ---------------- rates ----------------

    private void loadRates() {
        try {
            String s = Prefs.sp(this).getString("rates", null);
            if (s == null) return;
            JSONObject o = new JSONObject(s);
            ratesTime = o.getLong("t");
            JSONObject r = o.getJSONObject("rates");
            Map<String, Double> m = new LinkedHashMap<>();
            for (java.util.Iterator<String> it = r.keys(); it.hasNext(); ) { String k = it.next(); m.put(k, r.getDouble(k)); }
            rates = m;
        } catch (Exception ignored) {}
    }

    private void fetchRates() {
        if (fetching) return;
        fetching = true;
        bg.execute(() -> {
            try {
                HttpURLConnection h = (HttpURLConnection) new URL("https://open.er-api.com/v6/latest/USD").openConnection();
                h.setConnectTimeout(8000);
                h.setReadTimeout(10000);
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                try (InputStream in = h.getInputStream()) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                }
                JSONObject j = new JSONObject(bo.toString("UTF-8"));
                JSONObject all = j.getJSONObject("rates");
                JSONObject keep = new JSONObject();
                for (String c : MONEY) if (all.has(c)) keep.put(c, all.getDouble(c));
                JSONObject save = new JSONObject();
                long t = j.optLong("time_last_update_unix", System.currentTimeMillis() / 1000) * 1000;
                save.put("t", t);
                save.put("rates", keep);
                Prefs.sp(this).edit().putString("rates", save.toString()).apply();
                ui.post(() -> { loadRates(); fetching = false; rebuild(); });
            } catch (Exception e) {
                ui.post(() -> { fetching = false; toast("Couldn't get rates. Are you online?"); rebuild(); });
            }
        });
    }
}
