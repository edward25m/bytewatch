using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;

namespace ByteWatch
{
    sealed class MainForm : Form
    {
        readonly HeaderBar header;
        readonly LivePage live = new LivePage();
        readonly HistoryPage history = new HistoryPage();
        readonly SettingsPage settings = new SettingsPage();
        readonly Panel host = new Panel { Dock = DockStyle.Fill };
        readonly Timer timer = new Timer { Interval = 1000 };
        public int Tab { get; private set; }

        public MainForm()
        {
            using (var g = CreateGraphics()) Page.S = g.DpiX / 96f;
            Text = "ByteWatch";
            Icon = Program.AppIcon();
            StartPosition = FormStartPosition.CenterScreen;
            var wa = Screen.PrimaryScreen.WorkingArea;
            Size = new Size(Math.Min((int)(1180 * Page.S), wa.Width - 40), Math.Min((int)(800 * Page.S), wa.Height - 40));
            MinimumSize = new Size((int)(900 * Page.S), (int)(620 * Page.S));
            BackColor = Theme.Bg;

            header = new HeaderBar(this) { Dock = DockStyle.Top, Height = (int)(68 * Page.S) };
            host.Controls.Add(live);
            host.Controls.Add(history);
            host.Controls.Add(settings);
            Controls.Add(host);
            Controls.Add(header);
            ShowTab(0);

            timer.Tick += (s, e) =>
            {
                if (!Visible || WindowState == FormWindowState.Minimized) return;
                header.Invalidate();
                if (Tab == 0) live.Invalidate();
                else if (Tab == 1) history.Refresh(false);
                else settings.Invalidate();
            };
            timer.Start();

            Theme.Changed += () =>
            {
                if (IsDisposed) return;
                BeginInvoke((Action)(() =>
                {
                    BackColor = Theme.Bg;
                    Theme.ApplyTitleBar(this);
                    header.Invalidate(); live.Invalidate(); history.Invalidate(); settings.Invalidate();
                }));
            };
            Net.Changed += () => { try { BeginInvoke((Action)header.Invalidate); } catch { } };
        }

        protected override void OnHandleCreated(EventArgs e)
        {
            base.OnHandleCreated(e);
            Theme.ApplyTitleBar(this);
        }

        public void ShowTab(int t)
        {
            Tab = t;
            live.Visible = t == 0;
            history.Visible = t == 1;
            settings.Visible = t == 2;
            if (t == 1) history.Refresh(true);
            if (t == 2) settings.Reload();
            (t == 0 ? (Control)live : t == 1 ? (Control)history : (Control)settings).Focus();
            header.Invalidate();
        }

        public void Reveal()
        {
            if (!Visible) Show();
            if (WindowState == FormWindowState.Minimized) WindowState = FormWindowState.Normal;
            Activate();
            BringToFront();
        }

        protected override void OnFormClosing(FormClosingEventArgs e)
        {
            if (e.CloseReason == CloseReason.UserClosing)
            {
                e.Cancel = true; // keeps tracking in the tray
                Hide();
                Program.Tray?.HintOnce();
                return;
            }
            base.OnFormClosing(e);
        }
    }

    /// Top bar: logo, tabs, current network.
    sealed class HeaderBar : Page
    {
        readonly MainForm form;
        public HeaderBar(MainForm f) { form = f; Dock = DockStyle.Top; }

        protected override void Draw(Graphics g)
        {
            int pad = D(20);
            // logo
            var logo = new Rectangle(pad, (Height - D(34)) / 2, D(34), D(34));
            Logo.Paint(g, logo);
            Write(g, "ByteWatch", F(13f, FontStyle.Bold), Theme.Text, new Rectangle(logo.Right + D(10), 0, D(140), Height));

            int x = logo.Right + D(150);
            string[] tabs = { "Live", "History", "Settings" };
            for (int i = 0; i < tabs.Length; i++)
            {
                int ii = i;
                x = Pill(g, x, (Height - D(34)) / 2, tabs[i], form.Tab == i, () => form.ShowTab(ii), 34, 10f).Right + D(8);
            }

            // network chip
            string label = Net.Kind == "none" ? "Offline" : (Net.Kind == "wifi" ? "Wi-Fi: " : "") + Net.Name;
            var f = F(9f);
            int w = TextWidth(label, f) + D(40);
            var r = new Rectangle(Width - pad - w, (Height - D(30)) / 2, w, D(30));
            Fill(g, r, Theme.Surface, r.Height / 2f);
            using (var path = Round(r, r.Height / 2f)) using (var p = new Pen(Theme.Border)) g.DrawPath(p, path);
            Color dot = !Tracker.Live ? Theme.Warn : Net.Kind == "none" ? Theme.Muted : Theme.Ok;
            using (var b = new SolidBrush(dot)) g.FillEllipse(b, r.X + D(14), r.Y + r.Height / 2 - D(4), D(8), D(8));
            Write(g, label, f, Theme.Text, new Rectangle(r.X + D(28), r.Y, r.Width - D(34), r.Height));
            AddHot(r, null, Tracker.Live ? "Data is being counted on this network" : "Live tracking is off (see Settings)", "netchip");

            using (var p = new Pen(Theme.Border)) g.DrawLine(p, 0, Height - 1, Width, Height - 1);
        }
    }

    /// The ByteWatch mark: a blue rounded square with a down and an up arrow.
    static class Logo
    {
        public static void Paint(Graphics g, Rectangle r)
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            using (var path = Page.Round(r, r.Width * 0.28f))
            using (var b = new LinearGradientBrush(r, Color.FromArgb(0x3B, 0x82, 0xF6), Color.FromArgb(0x63, 0x66, 0xF1), 45f))
                g.FillPath(b, path);
            float s = r.Width / 34f;
            using (var p = new Pen(Color.White, 2.6f * s) { StartCap = LineCap.Round, EndCap = LineCap.Round, LineJoin = LineJoin.Round })
            {
                float lx = r.X + 12 * s, rx = r.X + 22 * s, top = r.Y + 9 * s, bot = r.Y + 25 * s;
                g.DrawLine(p, lx, top, lx, bot);
                g.DrawLines(p, new[] { new PointF(lx - 4 * s, bot - 4 * s), new PointF(lx, bot), new PointF(lx + 4 * s, bot - 4 * s) });
                g.DrawLine(p, rx, bot, rx, top);
                g.DrawLines(p, new[] { new PointF(rx - 4 * s, top + 4 * s), new PointF(rx, top), new PointF(rx + 4 * s, top + 4 * s) });
            }
        }
    }
}
