using System;
using System.Diagnostics;
using System.Drawing;
using System.Threading;
using System.Windows.Forms;

namespace ByteWatch
{
    sealed class SettingsPage : Page
    {
        bool? startsWithWindows;   // read from Windows in the background (slow-ish)
        int scroll, content;

        public void Reload()
        {
            new Thread(() =>
            {
                bool on = Admin.IsElevated() ? Admin.StartsWithWindows() : Autostart.IsOn() || Admin.StartsWithWindows();
                startsWithWindows = on;
                try { BeginInvoke((Action)Invalidate); } catch { }
            }) { IsBackground = true }.Start();
        }

        protected override void Draw(Graphics g)
        {
            int pad = D(20);
            int w = Math.Min(Width - pad * 2, D(820));
            int x = (Width - w) / 2, y = pad - scroll;
            int top = y;

            y = Section(g, x, y, w, "Appearance");
            y = Row(g, x, y, w, "Theme", "Follows Windows' light or dark mode unless you pick one.", (r) =>
            {
                int px = r.Right;
                foreach (var (val, label) in new[] { ("dark", "Dark"), ("light", "Light"), ("system", "Same as Windows") })
                {
                    var f = F(9f, Config.Theme == val ? FontStyle.Bold : FontStyle.Regular);
                    px -= TextWidth(label, f) + D(26);
                    var v = val;
                    Pill(g, px, r.Y + (r.Height - D(30)) / 2, label, Config.Theme == val, () => { Config.Theme = v; Config.Save(); Theme.Reload(); }, 30, 9f);
                    px -= D(8);
                }
            });

            y = Section(g, x, y + D(10), w, "Tracking");
            bool elevated = Admin.IsElevated();
            y = Row(g, x, y, w, "Live tracking",
                Tracker.Live ? "On. ByteWatch sees every app's traffic, byte by byte." :
                elevated ? (Tracker.Problem ?? "Stopped.") : "Off. Windows only shows each app's traffic to administrator apps.",
                (r) =>
                {
                    if (Tracker.Live)
                    {
                        Fill(g, new Rectangle(r.Right - D(64), r.Y + r.Height / 2 - D(13), D(64), D(26)), Color.FromArgb(Theme.Dark ? 60 : 36, Theme.Ok), D(13));
                        Write(g, "On", F(9f, FontStyle.Bold), Theme.Ok, new Rectangle(r.Right - D(64), r.Y, D(64), r.Height), TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
                    }
                    else Button(g, new Rectangle(r.Right - D(120), r.Y + r.Height / 2 - D(17), D(120), D(34)), elevated ? "Try again" : "Turn on",
                        () => { if (elevated) Tracker.StartEngine(); else Admin.Setup(false); Invalidate(); }, true);
                });
            y = Row(g, x, y, w, "Count home-network traffic",
                "Off: only internet data is counted. On: also counts copying between devices at home (like PC Remote transfers).",
                (r) => Switch(g, new Rectangle(r.Right - D(46), r.Y + r.Height / 2 - D(12), D(46), D(24)), Config.CountLocal, Theme.Down,
                    () => { Config.CountLocal = !Config.CountLocal; Config.Save(); Invalidate(); }));
            y = Row(g, x, y, w, "Start with Windows", "Opens quietly in the tray when you sign in, so no data is missed.",
                (r) =>
                {
                    bool on = startsWithWindows ?? false;
                    Switch(g, new Rectangle(r.Right - D(46), r.Y + r.Height / 2 - D(12), D(46), D(24)), on, Theme.Down, () => SetStart(!on),
                        startsWithWindows == null ? "Checking…" : null, startsWithWindows != null);
                });

            y = Section(g, x, y + D(10), w, "Blocked apps");
            int nBlocked;
            lock (Config.Blocked) nBlocked = Config.Blocked.Count;
            y = Row(g, x, y, w, nBlocked == 0 ? "No apps are blocked" : nBlocked + (nBlocked == 1 ? " app is" : " apps are") + " blocked from the internet",
                "Block or allow apps with the switches on the Live page.",
                (r) =>
                {
                    if (nBlocked > 0)
                        Button(g, new Rectangle(r.Right - D(130), r.Y + r.Height / 2 - D(17), D(130), D(34)), "Allow all", () => UnblockAll());
                });

            y = Section(g, x, y + D(10), w, "Updates");
            y = Row(g, x, y, w, "ByteWatch " + Program.Version, "Check GitHub for a newer version.",
                (r) => Button(g, new Rectangle(r.Right - D(160), r.Y + r.Height / 2 - D(17), D(160), D(34)), "Check for updates",
                    () => new Thread(() => Updater.CheckInteractive()) { IsBackground = true }.Start(), true));
            y = Row(g, x, y, w, "Check automatically", "Looks once a day and tells you when an update is ready (it never downloads by itself).",
                (r) => Switch(g, new Rectangle(r.Right - D(46), r.Y + r.Height / 2 - D(12), D(46), D(24)), Config.AutoUpdateCheck, Theme.Down,
                    () => { Config.AutoUpdateCheck = !Config.AutoUpdateCheck; Config.Save(); Invalidate(); }));

            y = Section(g, x, y + D(10), w, "Your data");
            y = Row(g, x, y, w, "History is kept forever", "One small file per day, on this laptop only: " + Config.DataDir,
                (r) => Button(g, new Rectangle(r.Right - D(130), r.Y + r.Height / 2 - D(17), D(130), D(34)), "Open folder",
                    () => { try { Process.Start("explorer.exe", "\"" + Config.DataDir + "\""); } catch { } }));
            y = Row(g, x, y, w, "Uninstall ByteWatch", "Removes the app, its start-up task and its firewall blocks. You choose whether to keep the history.",
                (r) => Button(g, new Rectangle(r.Right - D(130), r.Y + r.Height / 2 - D(17), D(130), D(34)), "Uninstall", () => Program.Uninstall()));

            content = y + scroll - top + pad;
        }

        int Section(Graphics g, int x, int y, int w, string title)
        {
            Write(g, title.ToUpperInvariant(), F(8.5f, FontStyle.Bold), Theme.Muted, new Rectangle(x + D(4), y, w, D(28)));
            return y + D(30);
        }

        int Row(Graphics g, int x, int y, int w, string title, string desc, Action<Rectangle> control)
        {
            var r = new Rectangle(x, y, w, D(72));
            Card(g, r);
            Write(g, title, F(10f, FontStyle.Bold), Theme.Text, new Rectangle(x + D(18), y + D(12), w - D(330), D(24)));
            TextRenderer.DrawText(g, desc, F(8.5f), new Rectangle(x + D(18), y + D(36), w - D(330), D(32)), Theme.Muted,
                TextFormatFlags.WordBreak | TextFormatFlags.NoPrefix | TextFormatFlags.EndEllipsis);
            control(new Rectangle(x + w - D(320), y, D(302), r.Height));
            return y + r.Height + D(8);
        }

        void SetStart(bool on)
        {
            startsWithWindows = null;
            Invalidate();
            new Thread(() =>
            {
                if (Admin.IsElevated()) Admin.SetStartWithWindows(on);
                else Autostart.Set(on);
                Reload();
            }) { IsBackground = true }.Start();
        }

        void UnblockAll()
        {
            if (MessageBox.Show(FindForm(), "Allow every blocked app to use the internet again?", "ByteWatch", MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes) return;
            new Thread(() =>
            {
                Blocker.RemoveAll();
                lock (Config.Blocked) Config.Blocked.Clear();
                Config.Save();
                try { BeginInvoke((Action)Invalidate); } catch { }
            }) { IsBackground = true }.Start();
        }

        protected override void OnMouseWheel(MouseEventArgs e)
        {
            base.OnMouseWheel(e);
            scroll = Math.Max(0, Math.Min(scroll - e.Delta / 120 * D(60), Math.Max(0, content - Height)));
            Invalidate();
        }
    }
}
