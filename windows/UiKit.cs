using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Text;
using System.Globalization;
using System.Runtime.InteropServices;
using System.Windows.Forms;
using Microsoft.Win32;

namespace ByteWatch
{
    static class Theme
    {
        public static bool Dark;
        public static Color Bg, Surface, Surface2, Border, Text, Muted, Down, Up, Warn, Ok, Hover;
        public static event Action Changed;

        static Theme()
        {
            Load();
            SystemEvents.UserPreferenceChanged += (s, e) =>
            {
                if (e.Category == UserPreferenceCategory.General || e.Category == UserPreferenceCategory.VisualStyle) Reload();
            };
        }

        public static void Reload() { Load(); Changed?.Invoke(); }

        static bool SystemDark()
        {
            try
            {
                using (var k = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize"))
                    return Convert.ToInt32(k?.GetValue("AppsUseLightTheme", 1) ?? 1) == 0;
            }
            catch { return false; }
        }

        static void Load()
        {
            Dark = Config.Theme == "dark" || (Config.Theme != "light" && SystemDark());
            Down = Color.FromArgb(0x3B, 0x82, 0xF6);   // blue
            Up = Color.FromArgb(0x8B, 0x5C, 0xF6);     // violet
            Warn = Color.FromArgb(0xF5, 0x9E, 0x0B);   // amber (blocked)
            Ok = Color.FromArgb(0x10, 0xB9, 0x81);
            if (Dark)
            {
                Bg = Color.FromArgb(0x0B, 0x11, 0x1E);
                Surface = Color.FromArgb(0x13, 0x1B, 0x2D);
                Surface2 = Color.FromArgb(0x1C, 0x26, 0x3D);
                Border = Color.FromArgb(0x26, 0x32, 0x4C);
                Text = Color.FromArgb(0xE8, 0xEE, 0xF8);
                Muted = Color.FromArgb(0x8B, 0x98, 0xB3);
                Hover = Color.FromArgb(0x1A, 0x24, 0x3A);
            }
            else
            {
                Bg = Color.FromArgb(0xF3, 0xF6, 0xFB);
                Surface = Color.White;
                Surface2 = Color.FromArgb(0xEE, 0xF2, 0xF8);
                Border = Color.FromArgb(0xE3, 0xE8, 0xF0);
                Text = Color.FromArgb(0x0F, 0x17, 0x2A);
                Muted = Color.FromArgb(0x64, 0x74, 0x8B);
                Hover = Color.FromArgb(0xF5, 0xF8, 0xFD);
            }
        }

        [DllImport("dwmapi.dll")] static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int value, int size);

        /// Dark or light window title bar to match.
        public static void ApplyTitleBar(Form f)
        {
            try
            {
                int v = Dark ? 1 : 0;
                if (DwmSetWindowAttribute(f.Handle, 20, ref v, 4) != 0) DwmSetWindowAttribute(f.Handle, 19, ref v, 4);
                int corner = 2; // rounded corners on Windows 11
                DwmSetWindowAttribute(f.Handle, 33, ref corner, 4);
            }
            catch { }
        }

        public static Color Mix(Color a, Color b, double t) =>
            Color.FromArgb((int)(a.R + (b.R - a.R) * t), (int)(a.G + (b.G - a.G) * t), (int)(a.B + (b.B - a.B) * t));
    }

    static class Fmt
    {
        static readonly CultureInfo C = CultureInfo.InvariantCulture;

        public static string Bytes(long b)
        {
            if (b < 1024) return b + " B";
            double v = b / 1024.0;
            if (v < 1024) return v.ToString(v < 10 ? "0.00" : v < 100 ? "0.0" : "0", C) + " KB";
            v /= 1024;
            if (v < 1024) return v.ToString(v < 10 ? "0.00" : v < 100 ? "0.0" : "0", C) + " MB";
            v /= 1024;
            return v.ToString(v < 10 ? "0.00" : v < 100 ? "0.0" : "0", C) + " GB";
        }

        public static string Speed(long bps) => bps <= 0 ? "0 KB/s" : Bytes(bps) + "/s";
        public static string Exact(long b) => b.ToString("N0", C) + " bytes";
    }

    /// A clickable area registered while painting.
    sealed class Hot
    {
        public Rectangle R;
        public Action Click;
        public string Tip;
        public string Id;
    }

    /// Base for the custom-drawn pages: crisp text, rounded cards, hover + click areas, a tooltip.
    class Page : Control
    {
        protected readonly List<Hot> hots = new List<Hot>();
        protected Hot hover;
        protected Point mouse = new Point(-1, -1);
        readonly ToolTip tip = new ToolTip { InitialDelay = 350, ReshowDelay = 100, AutoPopDelay = 15000 };
        string tipText;
        public static float S = 1f;

        public Page()
        {
            SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.UserPaint | ControlStyles.ResizeRedraw | ControlStyles.Selectable, true);
            Dock = DockStyle.Fill;
        }

        protected int D(float v) => (int)Math.Round(v * S);
        protected static Font F(float size, FontStyle st = FontStyle.Regular) => Fonts.Get(size, st); // points: Windows scales them with DPI

        protected override void OnPaint(PaintEventArgs e)
        {
            hots.Clear();
            var g = e.Graphics;
            g.Clear(Theme.Bg);
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;
            g.InterpolationMode = InterpolationMode.HighQualityBicubic;
            Draw(g);
            // keep the hover in step after a repaint
            var h = HitTest(mouse);
            if (h?.Id != hover?.Id) hover = h;
            UpdateTip();
        }

        protected virtual void Draw(Graphics g) { }

        protected Hot AddHot(Rectangle r, Action click, string tip = null, string id = null)
        {
            var h = new Hot { R = r, Click = click, Tip = tip, Id = id ?? (r.X + "," + r.Y + "," + r.Width) };
            hots.Add(h);
            return h;
        }

        protected bool IsHover(Rectangle r) => r.Contains(mouse);

        Hot HitTest(Point p)
        {
            for (int i = hots.Count - 1; i >= 0; i--) if (hots[i].R.Contains(p)) return hots[i];
            return null;
        }

        protected override void OnMouseMove(MouseEventArgs e)
        {
            base.OnMouseMove(e);
            mouse = e.Location;
            var h = HitTest(mouse);
            Cursor = h?.Click != null ? Cursors.Hand : Cursors.Default;
            if (h?.Id != hover?.Id) { hover = h; Invalidate(); }
            UpdateTip();
        }

        void UpdateTip()
        {
            string t = hover?.Tip;
            if (t == tipText) return;
            tipText = t;
            if (t == null) tip.Hide(this); else tip.SetToolTip(this, t);
            if (t == null) tip.SetToolTip(this, null);
        }

        protected override void OnMouseLeave(EventArgs e)
        {
            base.OnMouseLeave(e);
            mouse = new Point(-1, -1);
            hover = null;
            Cursor = Cursors.Default;
            Invalidate();
        }

        protected override void OnMouseDown(MouseEventArgs e)
        {
            base.OnMouseDown(e);
            Focus();
            if (e.Button != MouseButtons.Left) return;
            var h = HitTest(e.Location);
            h?.Click?.Invoke();
        }

        // ---------- drawing helpers ----------

        public static GraphicsPath Round(RectangleF r, float rad)
        {
            var p = new GraphicsPath();
            float d = Math.Min(rad * 2, Math.Min(r.Width, r.Height));
            if (d <= 0) { p.AddRectangle(r); return p; }
            p.AddArc(r.X, r.Y, d, d, 180, 90);
            p.AddArc(r.Right - d, r.Y, d, d, 270, 90);
            p.AddArc(r.Right - d, r.Bottom - d, d, d, 0, 90);
            p.AddArc(r.X, r.Bottom - d, d, d, 90, 90);
            p.CloseFigure();
            return p;
        }

        protected void Card(Graphics g, Rectangle r)
        {
            using (var path = Round(r, D(14)))
            {
                using (var b = new SolidBrush(Theme.Surface)) g.FillPath(b, path);
                using (var pen = new Pen(Theme.Border, 1)) g.DrawPath(pen, path);
            }
        }

        protected void Fill(Graphics g, Rectangle r, Color c, float radius)
        {
            using (var path = Round(r, radius))
            using (var b = new SolidBrush(c)) g.FillPath(b, path);
        }

        protected static void Write(Graphics g, string s, Font f, Color c, Rectangle r,
            TextFormatFlags flags = TextFormatFlags.Left | TextFormatFlags.VerticalCenter)
        {
            TextRenderer.DrawText(g, s, f, r, c, flags | TextFormatFlags.NoPrefix | TextFormatFlags.EndEllipsis | TextFormatFlags.SingleLine);
        }

        protected static int TextWidth(string s, Font f) => TextRenderer.MeasureText(s, f, Size.Empty, TextFormatFlags.NoPadding | TextFormatFlags.NoPrefix).Width;

        /// A rounded pill button; returns its rectangle.
        protected Rectangle Pill(Graphics g, int x, int y, string label, bool selected, Action click, int h = 30, float size = 9.5f)
        {
            var f = F(size, selected ? FontStyle.Bold : FontStyle.Regular);
            int w = TextWidth(label, f) + D(26);
            var r = new Rectangle(x, y, w, D(h));
            Color bg = selected ? Theme.Down : (IsHover(r) ? Theme.Surface2 : Theme.Surface);
            Fill(g, r, bg, r.Height / 2f);
            if (!selected) using (var path = Round(r, r.Height / 2f)) using (var p = new Pen(Theme.Border)) g.DrawPath(p, path);
            Write(g, label, f, selected ? Color.White : Theme.Text, r, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
            AddHot(r, click, null, "pill:" + label);
            return r;
        }

        protected Rectangle Button(Graphics g, Rectangle r, string label, Action click, bool primary = false)
        {
            bool hov = IsHover(r);
            Color bg = primary ? (hov ? Theme.Mix(Theme.Down, Color.Black, 0.12) : Theme.Down) : (hov ? Theme.Surface2 : Theme.Surface);
            Fill(g, r, bg, D(8));
            if (!primary) using (var path = Round(r, D(8))) using (var p = new Pen(Theme.Border)) g.DrawPath(p, path);
            Write(g, label, F(9.5f, FontStyle.Bold), primary ? Color.White : Theme.Text, r, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
            AddHot(r, click, null, "btn:" + label);
            return r;
        }

        /// An on/off switch.
        protected void Switch(Graphics g, Rectangle r, bool on, Color onColor, Action click, string tip = null, bool enabled = true)
        {
            Color track = on ? onColor : (Theme.Dark ? Color.FromArgb(0x33, 0x40, 0x5C) : Color.FromArgb(0xCB, 0xD5, 0xE1));
            if (!enabled) track = Theme.Mix(track, Theme.Surface, 0.55);
            Fill(g, r, track, r.Height / 2f);
            int k = r.Height - D(6);
            var knob = new Rectangle(on ? r.Right - k - D(3) : r.X + D(3), r.Y + D(3), k, k);
            using (var b = new SolidBrush(Color.White)) g.FillEllipse(b, knob);
            if (enabled || tip != null) AddHot(Rectangle.Inflate(r, D(4), D(6)), enabled ? click : null, tip, "sw:" + r.X + "," + r.Y);
        }

        protected void Arrow(Graphics g, int cx, int cy, bool up, Color c, int size)
        {
            float s = size / 2f;
            var pts = up
                ? new[] { new PointF(cx - s, cy + s * 0.45f), new PointF(cx, cy - s * 0.55f), new PointF(cx + s, cy + s * 0.45f) }
                : new[] { new PointF(cx - s, cy - s * 0.45f), new PointF(cx, cy + s * 0.55f), new PointF(cx + s, cy - s * 0.45f) };
            using (var p = new Pen(c, Math.Max(1.6f, size / 6f)) { StartCap = LineCap.Round, EndCap = LineCap.Round, LineJoin = LineJoin.Round })
                g.DrawLines(p, pts);
        }

        protected void AppIcon(Graphics g, AppInfo a, Rectangle r)
        {
            var bmp = a.Icon;
            if (bmp != null) { g.DrawImage(bmp, r); return; }
            Color c = a.IsSystem ? Theme.Muted : Theme.Down;
            Fill(g, r, Color.FromArgb(Theme.Dark ? 60 : 36, c), D(7));
            string letter = string.IsNullOrEmpty(a.Name) ? "?" : a.Name.Substring(0, 1).ToUpperInvariant();
            Write(g, letter, F(10, FontStyle.Bold), c, r, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
        }

        protected void Scrollbar(Graphics g, Rectangle area, int content, int offset)
        {
            if (content <= area.Height) return;
            int h = Math.Max(D(30), area.Height * area.Height / content);
            int y = area.Y + (int)((area.Height - h) * (offset / (double)(content - area.Height)));
            Fill(g, new Rectangle(area.Right - D(5), y, D(4), h), Theme.Dark ? Color.FromArgb(0x3A, 0x48, 0x66) : Color.FromArgb(0xC5, 0xCF, 0xDD), D(2));
        }
    }

    static class Fonts
    {
        static readonly Dictionary<string, Font> cache = new Dictionary<string, Font>();
        static string family;

        public static Font Get(float size, FontStyle st)
        {
            if (family == null)
            {
                family = "Segoe UI";
                foreach (var ff in FontFamily.Families)
                    if (ff.Name == "Segoe UI Variable Text") { family = ff.Name; break; }
            }
            string k = size.ToString("0.0") + st;
            if (!cache.TryGetValue(k, out var f)) cache[k] = f = new Font(family, size, st, GraphicsUnit.Point);
            return f;
        }
    }
}
