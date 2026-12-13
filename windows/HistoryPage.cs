using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Globalization;
using System.Linq;
using System.Windows.Forms;

namespace ByteWatch
{
    /// "History": bar chart per hour / day / month, with the apps behind it. Kept forever.
    sealed class HistoryPage : Page
    {
        enum Span { Today, Week, Days30, ThisMonth, Year, All }

        sealed class Bucket
        {
            public string Label, Long;
            public long Down, Up;
            public readonly Dictionary<string, long[]> Apps = new Dictionary<string, long[]>();
            public long Total => Down + Up;
        }

        Span span = Span.Week;
        string net;                // null = every network
        int selected = -1;
        List<Bucket> buckets = new List<Bucket>();
        Bucket all = new Bucket();
        DateTime computedAt = DateTime.MinValue;
        int scroll, listContent, listView;
        static readonly CultureInfo C = CultureInfo.CurrentCulture;

        public void Refresh(bool force)
        {
            if (!force && (DateTime.Now - computedAt).TotalSeconds < 15) return;
            Compute();
            Invalidate();
        }

        void Compute()
        {
            computedAt = DateTime.Now;
            var today = DateTime.Today;
            var list = new List<Bucket>();
            Func<Cell, int> index;
            DateTime from;

            switch (span)
            {
                case Span.Today:
                    from = today;
                    for (int h = 0; h < 24; h++) list.Add(new Bucket { Label = h % 3 == 0 ? h.ToString("00") : "", Long = today.AddHours(h).ToString("HH:00", C) + "–" + today.AddHours(h + 1).ToString("HH:00", C) });
                    index = c => c.Hour;
                    break;
                case Span.Week:
                case Span.Days30:
                case Span.ThisMonth:
                    int days = span == Span.Week ? 7 : span == Span.Days30 ? 30 : today.Day;
                    from = today.AddDays(1 - days);
                    for (int i = 0; i < days; i++)
                    {
                        var d = from.AddDays(i);
                        list.Add(new Bucket
                        {
                            Label = span == Span.Week ? d.ToString("ddd", C) : (days <= 16 || i % 3 == 0 || i == days - 1 ? d.Day.ToString() : ""),
                            Long = d == today ? "Today" : d == today.AddDays(-1) ? "Yesterday" : d.ToString("ddd d MMM yyyy", C)
                        });
                    }
                    var f0 = from;
                    index = c => (int)(c.Day - f0).TotalDays;
                    break;
                default:
                    var firstMonth = new DateTime(today.Year, today.Month, 1).AddMonths(-11);
                    if (span == Span.All)
                    {
                        var fd = Store.FirstDay();
                        var fm = new DateTime(fd.Year, fd.Month, 1);
                        if (fm < firstMonth) firstMonth = fm;
                    }
                    from = firstMonth;
                    int months = (today.Year - firstMonth.Year) * 12 + today.Month - firstMonth.Month + 1;
                    for (int i = 0; i < months; i++)
                    {
                        var m = firstMonth.AddMonths(i);
                        list.Add(new Bucket { Label = months <= 14 || i % 3 == 0 ? m.ToString("MMM", C) : "", Long = m.ToString("MMMM yyyy", C) });
                    }
                    var fm0 = firstMonth;
                    index = c => (c.Day.Year - fm0.Year) * 12 + c.Day.Month - fm0.Month;
                    break;
            }

            var sum = new Bucket();
            foreach (var c in Store.Range(from, today))
            {
                if (net != null && c.Net != net) continue;
                int i = index(c);
                if (i < 0 || i >= list.Count) continue;
                Add(list[i], c);
                Add(sum, c);
            }
            buckets = list;
            all = sum;
            if (selected >= buckets.Count) selected = -1;
        }

        static void Add(Bucket b, Cell c)
        {
            b.Down += c.Down;
            b.Up += c.Up;
            if (!b.Apps.TryGetValue(c.App, out var v)) b.Apps[c.App] = v = new long[2];
            v[0] += c.Down;
            v[1] += c.Up;
        }

        void SetSpan(Span s) { span = s; selected = -1; scroll = 0; Compute(); Invalidate(); }

        protected override void Draw(Graphics g)
        {
            if (computedAt == DateTime.MinValue) Compute();
            int pad = D(20), gap = D(14);
            int x = pad, y = pad, w = Width - pad * 2;

            // ---- range + network ----
            int px = x;
            foreach (var (s, label) in new[] { (Span.Today, "Today"), (Span.Week, "7 days"), (Span.Days30, "30 days"), (Span.ThisMonth, "This month"), (Span.Year, "12 months"), (Span.All, "All time") })
            {
                var ss = s;
                px = Pill(g, px, y, label, span == s, () => SetSpan(ss), 32).Right + D(8);
            }
            string netLabel = (net ?? "All networks") + "  ▾";
            var nf = F(9.5f);
            int nw = TextWidth(netLabel, nf) + D(28);
            var nr = new Rectangle(x + w - nw, y, nw, D(32));
            Fill(g, nr, IsHover(nr) ? Theme.Surface2 : Theme.Surface, nr.Height / 2f);
            using (var path = Round(nr, nr.Height / 2f)) using (var p = new Pen(Theme.Border)) g.DrawPath(p, path);
            Write(g, netLabel, nf, Theme.Text, nr, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
            AddHot(nr, () => NetworkMenu(nr), "Show one network only (for example your phone's hotspot)", "net");
            y += D(32) + gap;

            // ---- summary cards ----
            var focus = selected >= 0 ? buckets[selected] : all;
            string focusName = selected >= 0 ? buckets[selected].Long : SpanName();
            int cw = (w - gap * 2) / 3, ch = D(92);
            Summary(g, new Rectangle(x, y, cw, ch), "Total · " + focusName, Fmt.Bytes(focus.Total),
                "↓ " + Fmt.Bytes(focus.Down) + "    ↑ " + Fmt.Bytes(focus.Up), Fmt.Exact(focus.Total));
            var nonEmpty = buckets.Where(b => b.Total > 0).ToList();
            string avgLabel = span == Span.Today ? "Average per hour" : span >= Span.Year ? "Average per month" : "Average per day";
            long avg = nonEmpty.Count == 0 ? 0 : all.Total / Math.Max(1, buckets.Count);
            var peak = nonEmpty.OrderByDescending(b => b.Total).FirstOrDefault();
            Summary(g, new Rectangle(x + cw + gap, y, cw, ch), avgLabel, Fmt.Bytes(avg),
                peak == null ? "No data yet" : "Busiest: " + peak.Long + " (" + Fmt.Bytes(peak.Total) + ")", null);
            var top = focus.Apps.OrderByDescending(kv => kv.Value[0] + kv.Value[1]).FirstOrDefault();
            string topName = top.Key == null ? "—" : Apps.Get(top.Key).Name;
            Summary(g, new Rectangle(x + (cw + gap) * 2, y, w - (cw + gap) * 2, ch), "Biggest user", topName,
                top.Key == null ? "No data yet" : Fmt.Bytes(top.Value[0] + top.Value[1]) + (focus.Total > 0 ? "  ·  " + (100.0 * (top.Value[0] + top.Value[1]) / focus.Total).ToString("0") + "% of total" : ""), null);
            y += ch + gap;

            // ---- chart ----
            int chartH = Math.Max(D(200), (Height - y) * 42 / 100);
            Chart(g, new Rectangle(x, y, w, chartH));
            y += chartH + gap;

            // ---- apps ----
            Table(g, new Rectangle(x, y, w, Height - y - pad), focus, focusName);
        }

        string SpanName()
        {
            switch (span)
            {
                case Span.Today: return "Today";
                case Span.Week: return "Last 7 days";
                case Span.Days30: return "Last 30 days";
                case Span.ThisMonth: return DateTime.Today.ToString("MMMM", C);
                case Span.Year: return "Last 12 months";
                default: return "All time";
            }
        }

        void Summary(Graphics g, Rectangle r, string label, string value, string sub, string tip)
        {
            Card(g, r);
            Write(g, label, F(9f), Theme.Muted, new Rectangle(r.X + D(16), r.Y + D(10), r.Width - D(28), D(24)));
            var vr = new Rectangle(r.X + D(14), r.Y + D(32), r.Width - D(26), D(32));
            Write(g, value, F(16f, FontStyle.Bold), Theme.Text, vr);
            if (tip != null) AddHot(vr, null, tip, "sum:" + label);
            Write(g, sub, F(8.5f), Theme.Muted, new Rectangle(r.X + D(16), r.Bottom - D(26), r.Width - D(28), D(20)));
        }

        void NetworkMenu(Rectangle anchor)
        {
            var m = new ContextMenuStrip { ShowImageMargin = false, Font = F(9.5f) };
            m.Items.Add("All networks", null, (s, e) => { net = null; selected = -1; Compute(); Invalidate(); });
            m.Items.Add(new ToolStripSeparator());
            foreach (var n in Store.Networks())
            {
                string nn = n;
                var it = m.Items.Add(n, null, (s, e) => { net = nn; selected = -1; Compute(); Invalidate(); });
                ((ToolStripMenuItem)it).Checked = n == net;
            }
            m.Show(this, new Point(anchor.Left, anchor.Bottom + D(4)));
        }

        void Chart(Graphics g, Rectangle r)
        {
            Card(g, r);
            Write(g, selected >= 0 ? "Click the bar again to see everything" : "Click a bar to see its apps", F(8.5f), Theme.Muted,
                new Rectangle(r.X + D(18), r.Y + D(10), D(300), D(22)));
            int lx = r.Right - D(210);
            Fill(g, new Rectangle(lx, r.Y + D(16), D(10), D(10)), Theme.Down, D(3));
            Write(g, "Download", F(8.5f), Theme.Muted, new Rectangle(lx + D(16), r.Y + D(10), D(80), D(22)));
            Fill(g, new Rectangle(lx + D(100), r.Y + D(16), D(10), D(10)), Theme.Up, D(3));
            Write(g, "Upload", F(8.5f), Theme.Muted, new Rectangle(lx + D(116), r.Y + D(10), D(80), D(22)));

            var plot = new Rectangle(r.X + D(74), r.Y + D(40), r.Width - D(94), r.Height - D(72));
            long max = Math.Max(1024, buckets.Count == 0 ? 0 : buckets.Max(b => b.Total));
            long top = 1024;
            while (top < max) top *= 2;
            if (top > max * 1.6 && top > 2048) top = (long)(max * 1.15);

            using (var gp = new Pen(Theme.Border) { DashStyle = DashStyle.Dot })
                for (int i = 0; i <= 4; i++)
                {
                    int gy = plot.Bottom - plot.Height * i / 4;
                    g.DrawLine(gp, plot.X, gy, plot.Right, gy);
                    Write(g, Fmt.Bytes(top * i / 4), F(7.5f), Theme.Muted, new Rectangle(r.X + D(4), gy - D(8), D(64), D(16)), TextFormatFlags.Right | TextFormatFlags.VerticalCenter);
                }

            int n = Math.Max(1, buckets.Count);
            float slot = plot.Width / (float)n;
            float bw = Math.Max(D(3), Math.Min(D(34), slot * 0.62f));
            for (int i = 0; i < buckets.Count; i++)
            {
                var b = buckets[i];
                float cx = plot.X + slot * i + slot / 2;
                var hit = new Rectangle((int)(plot.X + slot * i), plot.Y, (int)Math.Ceiling(slot), plot.Height);
                bool hov = IsHover(hit), sel = selected == i, dim = selected >= 0 && !sel;
                if (hov) Fill(g, hit, Theme.Hover, D(6));
                float hd = (float)(plot.Height * (b.Down / (double)top));
                float hu = (float)(plot.Height * (b.Up / (double)top));
                Color cd = dim ? Theme.Mix(Theme.Down, Theme.Surface, 0.6) : Theme.Down;
                Color cu = dim ? Theme.Mix(Theme.Up, Theme.Surface, 0.6) : Theme.Up;
                if (b.Total > 0)
                {
                    float total = Math.Max(D(2), hd + hu);
                    var full = new RectangleF(cx - bw / 2, plot.Bottom - total, bw, total);
                    using (var path = Round(full, Math.Min(D(5), bw / 2)))
                    {
                        var save = g.Clip;
                        g.SetClip(path, CombineMode.Intersect);
                        using (var bd = new SolidBrush(cd)) g.FillRectangle(bd, full.X, plot.Bottom - Math.Max(hd, total - hu), bw, Math.Max(hd, total - hu));
                        using (var bu = new SolidBrush(cu)) g.FillRectangle(bu, full.X, full.Y, bw, hu);
                        g.Clip = save;
                    }
                }
                if (!string.IsNullOrEmpty(b.Label))
                    Write(g, b.Label, F(7.5f), sel ? Theme.Text : Theme.Muted, new Rectangle((int)(cx - D(30)), plot.Bottom + D(6), D(60), D(18)), TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
                int ii = i;
                AddHot(hit, () => { selected = selected == ii ? -1 : ii; scroll = 0; Invalidate(); },
                    b.Long + "\nTotal: " + Fmt.Bytes(b.Total) + "\n↓ " + Fmt.Bytes(b.Down) + "   ↑ " + Fmt.Bytes(b.Up), "bar:" + i);
            }
        }

        void Table(Graphics g, Rectangle r, Bucket b, string title)
        {
            if (r.Height < D(90)) return;
            Card(g, r);
            int x = r.X + D(18);
            Write(g, "Apps · " + title + (net != null ? " · " + net : ""), F(10.5f, FontStyle.Bold), Theme.Text, new Rectangle(x, r.Y + D(10), r.Width - D(40), D(28)));
            int colShare = r.Right - D(200), colTotal = colShare - D(110), colUp = colTotal - D(110), colDown = colUp - D(110);
            int hy = r.Y + D(42);
            foreach (var (label, cx) in new[] { ("App", x), ("Download", colDown), ("Upload", colUp), ("Total", colTotal), ("Share", colShare) })
                Write(g, label, F(8.5f, FontStyle.Bold), Theme.Muted, new Rectangle(cx, hy, D(100), D(20)));

            var rows = b.Apps.OrderByDescending(kv => kv.Value[0] + kv.Value[1]).ToList();
            var area = new Rectangle(r.X + D(4), hy + D(26), r.Width - D(8), r.Bottom - hy - D(32));
            int rowH = D(40);
            listContent = rows.Count * rowH;
            listView = area.Height;
            scroll = Math.Max(0, Math.Min(scroll, listContent - listView));
            if (rows.Count == 0)
            {
                Write(g, "No data for this period yet.", F(9.5f), Theme.Muted, area, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
                return;
            }
            long max = rows[0].Value[0] + rows[0].Value[1];
            var clip = g.Clip;
            g.SetClip(area);
            int yy = area.Y - scroll;
            foreach (var kv in rows)
            {
                if (yy + rowH < area.Y) { yy += rowH; continue; }
                if (yy > area.Bottom) break;
                var app = Apps.Get(kv.Key);
                long t = kv.Value[0] + kv.Value[1];
                var row = new Rectangle(area.X, yy, area.Width - D(8), rowH);
                if (IsHover(row) && area.Contains(mouse)) Fill(g, Rectangle.Inflate(row, -D(4), -D(2)), Theme.Hover, D(10));
                AppIcon(g, app, new Rectangle(x, yy + (rowH - D(22)) / 2, D(22), D(22)));
                Write(g, app.Name, F(9.5f, FontStyle.Bold), Theme.Text, new Rectangle(x + D(32), yy, colDown - x - D(40), rowH));
                Write(g, Fmt.Bytes(kv.Value[0]), F(9.5f), Theme.Text, new Rectangle(colDown, yy, D(105), rowH));
                Write(g, Fmt.Bytes(kv.Value[1]), F(9.5f), Theme.Text, new Rectangle(colUp, yy, D(105), rowH));
                Write(g, Fmt.Bytes(t), F(9.5f, FontStyle.Bold), Theme.Text, new Rectangle(colTotal, yy, D(105), rowH));
                var bar = new Rectangle(colShare, yy + rowH / 2 - D(4), D(120), D(8));
                Fill(g, bar, Theme.Surface2, D(4));
                int fw = (int)(bar.Width * (t / (double)Math.Max(1, max)));
                if (fw > 0) Fill(g, new Rectangle(bar.X, bar.Y, Math.Max(D(8), fw), bar.Height), Theme.Down, D(4));
                Write(g, b.Total > 0 ? (100.0 * t / b.Total).ToString(t * 1000 < b.Total ? "0.0" : "0") + "%" : "", F(8.5f), Theme.Muted,
                    new Rectangle(bar.Right + D(8), yy, D(60), rowH));
                AddHot(new Rectangle(row.X, Math.Max(row.Y, area.Y), row.Width, Math.Min(row.Bottom, area.Bottom) - Math.Max(row.Y, area.Y)), null,
                    app.Name + (string.IsNullOrEmpty(app.Path) ? "" : "\n" + app.Path) + "\nTotal: " + Fmt.Exact(t) +
                    "\n  ↓ " + Fmt.Exact(kv.Value[0]) + "\n  ↑ " + Fmt.Exact(kv.Value[1]), "hrow:" + kv.Key);
                yy += rowH;
            }
            g.Clip = clip;
            Scrollbar(g, area, listContent, scroll);
        }

        protected override void OnMouseWheel(MouseEventArgs e)
        {
            base.OnMouseWheel(e);
            scroll = Math.Max(0, Math.Min(scroll - e.Delta / 120 * D(40) * 2, Math.Max(0, listContent - listView)));
            Invalidate();
        }
    }
}
