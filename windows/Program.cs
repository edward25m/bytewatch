using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Net;
using System.Reflection;
using System.Security.AccessControl;
using System.Security.Principal;
using System.Threading;
using System.Windows.Forms;
using Microsoft.Win32;

namespace ByteWatch
{
    static class Program
    {
        public const string RepoOwner = "edward25m";
        public const string RepoName = "bytewatch";
        public static string InstallDir => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Programs", "ByteWatch");
        public static string InstalledExe => Path.Combine(InstallDir, "ByteWatch.exe");
        public static string Version => Assembly.GetExecutingAssembly().GetName().Version.ToString(3);
        public static Tray Tray;
        public static MainForm Form;
        static System.Threading.Timer updateTimer;
        const string ShowEventName = "Local\\ByteWatch_Show_v1";

        static bool Has(string[] args, string a) => Array.IndexOf(args, a) >= 0;

        [STAThread]
        static void Main(string[] args)
        {
            ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);

            Mutex mutex;
            bool created;
            try { mutex = new Mutex(true, "Local\\ByteWatch_Single_v1", out created); }
            catch (UnauthorizedAccessException) { mutex = null; created = false; } // the admin copy owns it
            if (!created)
            {
                if (!Has(args, "--tray") && !Has(args, "--updated")) SignalShow();
                return;
            }

            try
            {
                string me = Assembly.GetExecutingAssembly().Location;
                if (!string.Equals(Path.GetFullPath(me), Path.GetFullPath(InstalledExe), StringComparison.OrdinalIgnoreCase) && !Has(args, "--portable"))
                {
                    if (Install(me))
                    {
                        mutex.ReleaseMutex();
                        mutex.Dispose();
                        Process.Start(new ProcessStartInfo(InstalledExe, "--firstrun") { UseShellExecute = true });
                        return;
                    }
                }

                Config.Load();

                // Not running as admin but the admin task exists: hand over to it (no prompt).
                if (!Admin.IsElevated() && !Has(args, "--portable") && Admin.TaskExists() && Admin.MayRelaunch())
                {
                    mutex.ReleaseMutex();
                    mutex.Dispose();
                    if (Admin.RunTask()) return;
                    mutex = new Mutex(true, "Local\\ByteWatch_Single_v1", out created);
                    if (!created) return;
                }

                bool updated = Has(args, "--updated");
                try
                {
                    string flag = Path.Combine(Config.Dir, "updated.flag");
                    if (File.Exists(flag)) { updated = true; File.Delete(flag); }
                }
                catch { }

                Apps.Load();
                Store.Init();
                Net.Start();
                Tracker.Start();

                Form = new MainForm();
                Tray = new Tray();
                ListenForShow();

                bool firstRun = Has(args, "--firstrun");
                bool startHidden = Has(args, "--tray") && !firstRun;
                if (!startHidden) Form.Show();
                else { var h = Form.Handle; } // create the window so it can be shown later

                if (updated) Tray.Balloon("ByteWatch updated", "You're now on version " + Version + ".");
                if (firstRun && !Admin.IsElevated() && !Admin.TaskExists())
                    Form.Shown += (s, e) => Form.BeginInvoke((Action)(() => Admin.Setup(true)));
                if (Config.AutoUpdateCheck)
                    updateTimer = new System.Threading.Timer(_ => Updater.CheckBackground(), null, TimeSpan.FromMinutes(2), TimeSpan.FromHours(24));

                Application.ApplicationExit += (s, e) => Tracker.Stop();
                Application.Run();
            }
            finally
            {
                try { mutex?.Dispose(); } catch { }
            }
        }

        static void SignalShow()
        {
            try
            {
                using (var ev = EventWaitHandle.OpenExisting(ShowEventName, EventWaitHandleRights.Modify | EventWaitHandleRights.Synchronize))
                    ev.Set();
            }
            catch
            {
                MessageBox.Show("ByteWatch is already running.\nLook for its icon near the clock.", "ByteWatch", MessageBoxButtons.OK, MessageBoxIcon.Information);
            }
        }

        /// A second launch (Start menu, desktop) just brings this window forward, even when this copy runs as admin.
        static void ListenForShow()
        {
            // Everyone may signal it, and the low integrity label lets a normal (non-admin) copy reach this admin copy.
            EventWaitHandle ev = null;
            try
            {
                var sec = new EventWaitHandleSecurity();
                sec.SetSecurityDescriptorSddlForm("D:(A;;0x1F0003;;;WD)S:(ML;;NW;;;LW)");
                ev = new EventWaitHandle(false, EventResetMode.AutoReset, ShowEventName, out _, sec);
            }
            catch (Exception ex) { Program.Log("show event (labelled): " + ex.Message); }
            if (ev == null)
            {
                try
                {
                    var sec = new EventWaitHandleSecurity();
                    sec.AddAccessRule(new EventWaitHandleAccessRule(new SecurityIdentifier(WellKnownSidType.WorldSid, null),
                        EventWaitHandleRights.Synchronize | EventWaitHandleRights.Modify, AccessControlType.Allow));
                    ev = new EventWaitHandle(false, EventResetMode.AutoReset, ShowEventName, out _, sec);
                }
                catch { return; }
            }
            new Thread(() =>
            {
                while (true)
                {
                    ev.WaitOne();
                    try { Form.BeginInvoke((Action)Form.Reveal); } catch { }
                }
            }) { IsBackground = true, Name = "show-listener" }.Start();
        }

        static bool Install(string me)
        {
            try
            {
                Directory.CreateDirectory(InstallDir);
                File.Copy(me, InstalledExe, true);
                Autostart.Set(true);
                Shortcut.CreateStartMenu();
                return true;
            }
            catch (Exception ex)
            {
                MessageBox.Show("Could not install ByteWatch:\n" + ex.Message + "\n\nIt will run from its current location instead.", "ByteWatch", MessageBoxButtons.OK, MessageBoxIcon.Warning);
                return false;
            }
        }

        public static void Exit()
        {
            try { Tracker.Stop(); } catch { }
            try { Tray?.Dispose(); } catch { }
            Environment.Exit(0);
        }

        public static void Uninstall()
        {
            var r = MessageBox.Show(Form, "Uninstall ByteWatch?\n\nYes = uninstall and keep your usage history (in case you install it again)\nNo = uninstall and delete the history too",
                "Uninstall ByteWatch", MessageBoxButtons.YesNoCancel, MessageBoxIcon.Question);
            if (r == DialogResult.Cancel) return;
            bool keep = r == DialogResult.Yes;
            try { Tracker.Stop(); } catch { }
            try { Blocker.RemoveAll(); } catch { }
            try { Autostart.Set(false); } catch { }
            try { Admin.DeleteTask(); } catch { }
            try { File.Delete(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), "ByteWatch.lnk")); } catch { }
            MessageBox.Show(Form, "ByteWatch has been removed.", "ByteWatch", MessageBoxButtons.OK, MessageBoxIcon.Information);
            try
            {
                string cmd = Path.Combine(Path.GetTempPath(), "ByteWatch_uninstall.cmd");
                File.WriteAllText(cmd,
                    "@echo off\r\nping 127.0.0.1 -n 3 >nul\r\n" +
                    "rmdir /s /q \"" + InstallDir + "\"\r\n" +
                    (keep ? "" : "rmdir /s /q \"" + Config.Dir + "\"\r\n") +
                    "del \"%~f0\"\r\n");
                Process.Start(new ProcessStartInfo("cmd.exe", "/c \"" + cmd + "\"") { UseShellExecute = false, CreateNoWindow = true });
            }
            catch { }
            try { Tray?.Dispose(); } catch { }
            Environment.Exit(0);
        }

        public static Icon AppIcon()
        {
            using (var s = Assembly.GetExecutingAssembly().GetManifestResourceStream("icon.ico"))
                return s != null ? new Icon(s) : SystemIcons.Application;
        }

        public static void Log(string msg)
        {
            try
            {
                Directory.CreateDirectory(Config.Dir);
                string path = Path.Combine(Config.Dir, "log.txt");
                var fi = new FileInfo(path);
                if (fi.Exists && fi.Length > 512 * 1024) fi.Delete();
                File.AppendAllText(path, DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss ") + msg + Environment.NewLine);
            }
            catch { }
        }
    }

    /// Used only when ByteWatch runs without admin mode.
    static class Autostart
    {
        const string Key = @"Software\Microsoft\Windows\CurrentVersion\Run";
        public static void Set(bool on)
        {
            using (var k = Registry.CurrentUser.OpenSubKey(Key, true) ?? Registry.CurrentUser.CreateSubKey(Key))
            {
                if (on) k.SetValue("ByteWatch", "\"" + Program.InstalledExe + "\" --tray");
                else k.DeleteValue("ByteWatch", false);
            }
        }
        public static bool IsOn()
        {
            using (var k = Registry.CurrentUser.OpenSubKey(Key, false))
                return k?.GetValue("ByteWatch") != null;
        }
    }

    static class Shortcut
    {
        public static void CreateStartMenu()
        {
            try
            {
                string lnk = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), "ByteWatch.lnk");
                Type t = Type.GetTypeFromProgID("WScript.Shell");
                object shell = Activator.CreateInstance(t);
                object sc = t.InvokeMember("CreateShortcut", BindingFlags.InvokeMethod, null, shell, new object[] { lnk });
                Type st = sc.GetType();
                st.InvokeMember("TargetPath", BindingFlags.SetProperty, null, sc, new object[] { Program.InstalledExe });
                st.InvokeMember("WorkingDirectory", BindingFlags.SetProperty, null, sc, new object[] { Program.InstallDir });
                st.InvokeMember("Description", BindingFlags.SetProperty, null, sc, new object[] { "Live data usage per app" });
                st.InvokeMember("Save", BindingFlags.InvokeMethod, null, sc, null);
            }
            catch (Exception ex) { Program.Log("shortcut: " + ex.Message); }
        }
    }

    sealed class Tray : IDisposable
    {
        readonly NotifyIcon icon;
        bool hinted;

        public Tray()
        {
            var menu = new ContextMenuStrip { ShowImageMargin = false };
            menu.Items.Add("Open ByteWatch", null, (s, e) => Program.Form.Reveal());
            menu.Items.Add("History", null, (s, e) => { Program.Form.Reveal(); Program.Form.ShowTab(1); });
            menu.Items.Add("Check for updates", null, (s, e) => new Thread(() => Updater.CheckInteractive()) { IsBackground = true }.Start());
            menu.Items.Add(new ToolStripSeparator());
            menu.Items.Add("Exit (stops tracking)", null, (s, e) => Program.Exit());
            icon = new NotifyIcon { Icon = Program.AppIcon(), Text = "ByteWatch", ContextMenuStrip = menu, Visible = true };
            icon.MouseClick += (s, e) => { if (e.Button == MouseButtons.Left) Program.Form.Reveal(); };
        }

        Action balloonClick;

        public void Balloon(string title, string text, Action click = null)
        {
            balloonClick = click;
            icon.BalloonTipClicked -= OnBalloon;
            icon.BalloonTipClicked += OnBalloon;
            icon.ShowBalloonTip(5000, title, text, ToolTipIcon.Info);
        }

        void OnBalloon(object s, EventArgs e) => balloonClick?.Invoke();

        public void HintOnce()
        {
            if (hinted) return;
            hinted = true;
            Balloon("ByteWatch is still counting", "It keeps tracking in the background. Click its icon near the clock to open it again.");
        }

        public void Dispose() { icon.Visible = false; icon.Dispose(); }
    }
}
