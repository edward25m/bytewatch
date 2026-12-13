using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Linq;
using System.Threading;
using System.Windows.Forms;

namespace ByteWatch
{
    /// "Live": speeds right now, today's and this month's totals, a moving graph and every app.
    sealed class LivePage : Page
    {
        bool showAll;          // false = active now, true = everything used today
        int sortCol = 0;       // 0 = download now, 1 = upload now, 2 = today
        int scroll;
        int listContent, listView;
        readonly HashSet<string> busy = new HashSet<string>();

        protected override void Draw(Graphics g)
        {
            int pad = D(20), gap = D(14);
            int x = pad, y = pad, w = Width - pad * 2;

            if (!Tracker.Live) y = Banner(g, x, y, w) + gap;

            // ---- 4 stat cards ----
            Tracker.Totals(out long td, out long tu, out long md, out long mu);
            int cw = (w - gap * 3) / 4, ch = D(104);
            StatCard(g, new Rectangle(x, y, cw, ch), "Download now", Fmt.Speed(Tracker.SpeedDown), "Highest: " + Fmt.Speed(Tracker.PeakDown), Theme.Down, false);
            StatCard(g, new Rectangle(x + (cw + gap), y, cw, ch), "Upload now", Fmt.Speed(Tracker.SpeedUp), "On " + Net.Name, Theme.Up, true);
            TotalCard(g, new Rectangle(x + (cw + gap) * 2, y, cw, ch), "Today", td, tu);
            TotalCard(g, new Rectangle(x + (cw + gap) * 3, y, w - (cw + gap) * 3, ch), DateTime.Today.ToString("MMMM"), md, mu);
            y += ch + gap;

            // ---- live graph ----
            int gh = D(170);
            Graph(g, new Rectangle(x, y, w, gh));
            y += gh + gap;

            // ---- apps ----
            AppList(g, new Rectangle(x, y, w, Height - y - pad));
        }

        int Banner(Graphics g, int x, int y, int w)
        {
            var r = new Rectangle(x, y, w, D(52));
            Fill(g, r, Color.FromArgb(Theme.Dark ? 50 : 30, Theme.Warn), D(12));
            bool elevated = Admin.IsElevated();
            string msg = elevated ? (Tracker.Problem ?? "Live tracking stopped.") : "Live tracking is off: Windows only shows each app's traffic to administrator apps.";
            Write(g, msg, F(9.5f), Theme.Text, new Rectangle(x + D(16), y, w - D(170), r.Height));
            Button(g, new Rectangle(r.Right - D(140), y + D(10), D(126), D(32)), elevated ? "Try again" : "Turn on",
                () => { if (elevated) { Tracker.StartEngine(); Invalidate(); } else Admin.Setup(false); }, true);
            return r.Bottom;
        }

        void StatCard(Graphics g, Rectangle r, string label, string value, string sub, Color c, bool up)
        {
            Card(g, r);
            var badge = new Rectangle(r.X + D(16), r.Y + D(16), D(26), D(26));
            Fill(g, badge, Color.FromArgb(Theme.Dark ? 60 : 34, c), D(8));
            Arrow(g, badge.X + badge.Width / 2, badge.Y + badge.Height / 2, up, c, D(12));
            Write(g, label, F(9.5f), Theme.Muted, new Rectangle(badge.Right + D(10), badge.Y, r.Width - D(60), badge.Height));
            Write(g, value, F(19f, FontStyle.Bold), Theme.Text, new Rectangle(r.X + D(14), r.Y + D(46), r.Width - D(24), D(34)));
            Write(g, sub, F(8.5f), Theme.Muted, new Rectangle(r.X + D(16), r.Bottom - D(26), r.Width - D(24), D(18)));
        }

        void TotalCard(Graphics g, Rectangle r, string label, long down, long up)
        {
            Card(g, r);
            Write(g, label, F(9.5f), Theme.Muted, new Rectangle(r.X + D(16), r.Y + D(16), r.Width - D(32), D(26)));
            var big = new Rectangle(r.X + D(14), r.Y + D(46), r.Width - D(24), D(34));
            Write(g, Fmt.Bytes(down + up), F(19f, FontStyle.Bold), Theme.Text, big);
            AddHot(big, null, Fmt.Exact(down + up) + "\nDownloaded: " + Fmt.Exact(down) + "\nUploaded: " + Fmt.Exact(up), "tot:" + label);
            int sx = r.X + D(16), sy = r.Bottom - D(26);
            Arrow(g, sx + D(5), sy + D(9), false, Theme.Down, D(9));
            string ds = Fmt.Bytes(down);
            Write(g, ds, F(8.5f), Theme.Muted, new Rectangle(sx + D(13), sy, D(110), D(18)));
            int ux = sx + D(13) + TextWidth(ds, F(8.5f)) + D(12);
            Arrow(g, ux + D(5), sy + D(9), true, Theme.Up, D(9));
            Write(g, Fmt.Bytes(up), F(8.5f), Theme.Muted, new Rectangle(ux + D(13), sy, D(110), D(18)));
        }

        void Graph(Graphics g, Rectangle r)
        {
            Card(g, r);
            Write(g, "Last 90 seconds", F(10.5f, FontStyle.Bold), Theme.Text, new Rectangle(r.X + D(18), r.Y + D(12), D(260), D(24)));
            // legend
            int lx = r.Right - D(210);
            Legend(g, lx, r.Y + D(16), Theme.Down, "Download");
            Legend(g, lx + D(100), r.Y + D(16), Theme.Up, "Upload");

            var plot = new Rectangle(r.X + D(78), r.Y + D(44), r.Width - D(98), r.Height - D(60));
            int n = Tracker.HistorySeconds, pos = Tracker.HistPos;
            var down = new long[n];
            var up = new long[n];
            for (int i = 0; i < n; i++)
            {
                int k = (pos + 1 + i) % n;
                down[i] = Tracker.HistDown[k];
                up[i] = Tracker.HistUp[k];
            }
            long max = Math.Max(Math.Max(down.Max(), up.Max()), 16 * 1024);
            max = Nice(max);

            // grid + labels
            using (var gp = new Pen(Theme.Border) { DashStyle = DashStyle.Dot })
                for (int i = 0; i <= 4; i++)
                {
                    int gy = plot.Bottom - plot.Height * i / 4;
                    g.DrawLine(gp, plot.X, gy, plot.Right, gy);
                    Write(g, Fmt.Speed(max * i / 4), F(7.5f), Theme.Muted, new Rectangle(r.X + D(4), gy - D(8), D(68), D(16)), TextFormatFlags.Right | TextFormatFlags.VerticalCenter);
                }

            Area(g, plot, up, max, Theme.Up);
            Area(g, plot, down, max, Theme.Down);
        }

        void Legend(Graphics g, int x, int y, Color c, string s)
        {
            Fill(g, new Rectangle(x, y + D(4), D(10), D(10)), c, D(3));
            Write(g, s, F(8.5f), Theme.Muted, new Rectangle(x + D(16), y - D(2), D(80), D(22)));
        }

        static long Nice(long v)
        {
            long m = 16 * 1024;
            while (m < v) m *= 2;
            return m;
        }

        void Area(Graphics g, Rectangle plot, long[] data, long max, Color c)
        {
            int n = data.Length;
            var pts = new PointF[n];
            for (int i = 0; i < n; i++)
                pts[i] = new PointF(plot.X + plot.Width * i / (float)(n - 1), plot.Bottom - (float)(plot.Height * Math.Min(1.0, data[i] / (double)max)));
            using (var path = new GraphicsPath())
            {
                path.AddLine(plot.X, plot.Bottom, pts[0].X, pts[0].Y);
                path.AddLines(pts);
                path.AddLine(pts[n - 1].X, pts[n - 1].Y, plot.Right, plot.Bottom);
                path.CloseFigure();
                using (var b = new LinearGradientBrush(new Rectangle(plot.X, plot.Y - 1, plot.Width, plot.Height + 2),
                           Color.FromArgb(Theme.Dark ? 110 : 80, c), Color.FromArgb(0, c), 90f))
                    g.FillPath(b, path);
            }
            using (var p = new Pen(c, D(2)) { LineJoin = LineJoin.Round })
                g.DrawLines(p, pts);
        }

        void AppList(Graphics g, Rectangle r)
        {
            if (r.Height < D(120)) return;
            Card(g, r);
            int x = r.X + D(18);
            Write(g, "Apps", F(10.5f, FontStyle.Bold), Theme.Text, new Rectangle(x, r.Y + D(12), D(80), D(28)));
            int px = x + D(60);
            px = Pill(g, px, r.Y + D(12), "Active now", !showAll, () => { showAll = false; scroll = 0; Invalidate(); }, 28, 9f).Right + D(8);
            Pill(g, px, r.Y + D(12), "Used today", showAll, () => { showAll = true; scroll = 0; Invalidate(); }, 28, 9f);

            // columns
            int colBlock = r.Right - D(96), colToday = colBlock - D(130), colUp = colToday - D(120), colDown = colUp - D(120);
            int hy = r.Y + D(52);
            Header(g, "Download", colDown, hy, 0);
            Header(g, "Upload", colUp, hy, 1);
            Header(g, "Today", colToday, hy, 2);
            Write(g, "Internet", F(8.5f, FontStyle.Bold), Theme.Muted, new Rectangle(colBlock, hy, D(80), D(22)), TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
            Write(g, "App", F(8.5f, FontStyle.Bold), Theme.Muted, new Rectangle(x, hy, D(100), D(22)));

            var now = DateTime.Now;
            var list = Tracker.Snapshot().Where(a => showAll ? a.TodayTotal > 0 : (a.SpeedDown + a.SpeedUp > 0 || (now - a.LastActive).TotalSeconds < 60)).ToList();
            switch (sortCol)
            {
                case 0: list = list.OrderByDescending(a => a.SpeedDown).ThenByDescending(a => a.SpeedUp).ThenByDescending(a => a.TodayTotal).ToList(); break;
                case 1: list = list.OrderByDescending(a => a.SpeedUp).ThenByDescending(a => a.SpeedDown).ThenByDescending(a => a.TodayTotal).ToList(); break;
                default: list = list.OrderByDescending(a => a.TodayTotal).ToList(); break;
            }

            var area = new Rectangle(r.X + D(4), hy + D(28), r.Width - D(8), r.Bottom - hy - D(36));
            int rowH = D(46);
            listContent = list.Count * rowH;
            listView = area.Height;
            scroll = Math.Max(0, Math.Min(scroll, listContent - listView));

            if (list.Count == 0)
            {
                Write(g, showAll ? "Nothing has used the internet today yet." : "No app is using the internet right now.",
                    F(9.5f), Theme.Muted, area, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
                return;
            }

            var clip = g.Clip;
            g.SetClip(area);
            int yy = area.Y - scroll;
            foreach (var a in list)
            {
                if (yy + rowH < area.Y) { yy += rowH; continue; }
                if (yy > area.Bottom) break;
                var row = new Rectangle(area.X, yy, area.Width - D(8), rowH);
                if (IsHover(row) && area.Contains(mouse)) Fill(g, Rectangle.Inflate(row, -D(4), -D(2)), Theme.Hover, D(10));
                bool blocked = Blocker.IsBlocked(a.App);
                AppIcon(g, a.App, new Rectangle(x, yy + (rowH - D(24)) / 2, D(24), D(24)));
                Write(g, a.App.Name, F(9.5f, FontStyle.Bold), blocked ? Theme.Muted : Theme.Text, new Rectangle(x + D(36), yy + D(4), colDown - x - D(44), D(22)));
                string sub = blocked ? "Blocked from the internet" : (a.App.IsSystem ? "Part of Windows" : System.IO.Path.GetFileName(a.App.Path ?? ""));
                Write(g, sub, F(8f), blocked ? Theme.Warn : Theme.Muted, new Rectangle(x + D(36), yy + D(23), colDown - x - D(44), D(18)));

                SpeedCell(g, a.SpeedDown, colDown, yy, rowH, Theme.Down);
                SpeedCell(g, a.SpeedUp, colUp, yy, rowH, Theme.Up);
                Write(g, Fmt.Bytes(a.TodayTotal), F(9.5f, FontStyle.Bold), Theme.Text, new Rectangle(colToday, yy, D(120), rowH));

                AddHot(new Rectangle(row.X, Math.Max(row.Y, area.Y), colBlock - row.X - D(4), Math.Min(row.Bottom, area.Bottom) - Math.Max(row.Y, area.Y)), null,
                    a.App.Name + (string.IsNullOrEmpty(a.App.Path) ? "" : "\n" + a.App.Path) +
                    "\nToday: " + Fmt.Exact(a.TodayTotal) + "\n  ↓ " + Fmt.Exact(a.TodayDown) + "\n  ↑ " + Fmt.Exact(a.TodayUp), "row:" + a.App.Key);

                var sw = new Rectangle(colBlock + D(20), yy + (rowH - D(22)) / 2, D(40), D(22));
                if (sw.Y >= area.Y && sw.Bottom <= area.Bottom)
                {
                    var app = a.App;
                    bool working;
                    lock (busy) working = busy.Contains(app.Key);
                    // switch ON = internet allowed
                    Switch(g, sw, !blocked, Theme.Ok, () => ToggleBlock(app, !blocked),
                        app.CanBlock ? (blocked ? "Blocked. Click to allow internet again." : "Click to block this app from the internet.") : "Windows parts can't be blocked.",
                        app.CanBlock && !working);
                }
                yy += rowH;
            }
            g.Clip = clip;
            Scrollbar(g, area, listContent, scroll);
        }

        void Header(Graphics g, string label, int x, int y, int col)
        {
            var r = new Rectangle(x, y, D(110), D(22));
            string s = label + (sortCol == col ? "  ▾" : "");
            Write(g, s, F(8.5f, FontStyle.Bold), sortCol == col ? Theme.Text : Theme.Muted, r);
            AddHot(r, () => { sortCol = col; Invalidate(); }, "Sort by " + label.ToLower(), "hdr:" + col);
        }

        void SpeedCell(Graphics g, long v, int x, int y, int h, Color c)
        {
            Color tc = v > 0 ? Theme.Text : Theme.Muted;
            if (v > 0) using (var b = new SolidBrush(c)) g.FillEllipse(b, x, y + h / 2 - D(3), D(6), D(6));
            Write(g, Fmt.Speed(v), F(9.5f), tc, new Rectangle(x + D(12), y, D(108), h));
        }

        void ToggleBlock(AppInfo app, bool block)
        {
            if (block && MessageBox.Show(FindForm(), "Block " + app.Name + " from the internet?\n\nIt won't be able to download or upload anything until you switch it back on.",
                    "ByteWatch", MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes) return;
            lock (busy) busy.Add(app.Key);
            Invalidate();
            new Thread(() =>
            {
                string err = Blocker.Set(app, block);
                lock (busy) busy.Remove(app.Key);
                try
                {
                    BeginInvoke((Action)(() =>
                    {
                        if (err != null) MessageBox.Show(FindForm(), err, "ByteWatch", MessageBoxButtons.OK, MessageBoxIcon.Information);
                        Invalidate();
                    }));
                }
                catch { }
            }) { IsBackground = true }.Start();
        }

        protected override void OnMouseWheel(MouseEventArgs e)
        {
            base.OnMouseWheel(e);
            scroll = Math.Max(0, Math.Min(scroll - e.Delta / 120 * D(46) * 2, Math.Max(0, listContent - listView)));
            Invalidate();
        }
    }
}
