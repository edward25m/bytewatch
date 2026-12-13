using System;
using System.Diagnostics;
using System.IO;
using System.Security.Principal;
using System.Text;
using System.Windows.Forms;

namespace ByteWatch
{
    /// Windows only shows each app's traffic to programs running as administrator.
    /// ByteWatch gets that through a Windows scheduled task: one "Yes" on the first run, then never again.
    static class Admin
    {
        public const string TaskName = "ByteWatch";

        public static bool IsElevated()
        {
            try { return new WindowsPrincipal(WindowsIdentity.GetCurrent()).IsInRole(WindowsBuiltInRole.Administrator); }
            catch { return false; }
        }

        static int Schtasks(string args, out string output)
        {
            output = "";
            try
            {
                var p = Process.Start(new ProcessStartInfo("schtasks", args)
                { CreateNoWindow = true, UseShellExecute = false, RedirectStandardOutput = true, RedirectStandardError = true });
                output = p.StandardOutput.ReadToEnd();
                p.WaitForExit(8000);
                return p.ExitCode;
            }
            catch { return -1; }
        }

        public static bool TaskExists() => Schtasks("/Query /TN \"" + TaskName + "\"", out _) == 0;

        /// True when the task starts ByteWatch at sign-in.
        public static bool StartsWithWindows()
        {
            if (Schtasks("/Query /TN \"" + TaskName + "\" /XML", out string xml) != 0) return false;
            int i = xml.IndexOf("<LogonTrigger>", StringComparison.Ordinal);
            if (i < 0) return false;
            int j = xml.IndexOf("</LogonTrigger>", i, StringComparison.Ordinal);
            string trig = j > i ? xml.Substring(i, j - i) : xml.Substring(i);
            return !trig.Contains("<Enabled>false</Enabled>");
        }

        public static bool RunTask() => Schtasks("/Run /TN \"" + TaskName + "\"", out _) == 0;

        /// Guards against a restart loop: at most one hand-over to the admin copy per minute.
        public static bool MayRelaunch()
        {
            try
            {
                Directory.CreateDirectory(Config.Dir);
                string f = Path.Combine(Config.Dir, "relaunch.txt");
                if (File.Exists(f) && long.TryParse(File.ReadAllText(f), out long t) && (DateTime.UtcNow - new DateTime(t)).TotalSeconds < 60) return false;
                File.WriteAllText(f, DateTime.UtcNow.Ticks.ToString());
                return true;
            }
            catch { return false; }
        }

        static string Exe()
        {
            string exe = Program.InstalledExe;
            return File.Exists(exe) ? exe : System.Reflection.Assembly.GetExecutingAssembly().Location;
        }

        /// First run (or from Settings): asks Windows once, creates the task and restarts ByteWatch through it.
        public static void Setup(bool firstTime)
        {
            if (firstTime)
            {
                var r = MessageBox.Show(
                    "Windows only lets administrator apps see how much data each app uses.\n\n" +
                    "ByteWatch will set itself up to start with Windows as administrator. Windows asks for permission once (click Yes), and never again after that.\n\n" +
                    "Set it up now?", "Welcome to ByteWatch", MessageBoxButtons.YesNo, MessageBoxIcon.Information);
                if (r != DialogResult.Yes) return;
            }
            try
            {
                string user = WindowsIdentity.GetCurrent().Name;
                string xml = Path.Combine(Path.GetTempPath(), "ByteWatch_task.xml");
                File.WriteAllText(xml, TaskXml(Exe(), user, true), Encoding.Unicode);
                string cmd = Path.Combine(Path.GetTempPath(), "ByteWatch_admin.cmd");
                File.WriteAllText(cmd,
                    "@echo off\r\n" +
                    "schtasks /Create /TN \"" + TaskName + "\" /XML \"" + xml + "\" /F\r\n" +
                    "ping 127.0.0.1 -n 2 >nul\r\n" +
                    "schtasks /Run /TN \"" + TaskName + "\"\r\n" +
                    "del \"" + xml + "\"\r\n");
                Process.Start(new ProcessStartInfo("cmd.exe", "/c \"" + cmd + "\"") { UseShellExecute = true, Verb = "runas", WindowStyle = ProcessWindowStyle.Hidden });
                Autostart.Set(false); // the task starts it from now on
                Program.Exit();       // the admin copy starts in a moment
            }
            catch (Exception ex)
            {
                MessageBox.Show("Admin mode wasn't set up (" + ex.Message + ").\nByteWatch will keep running, but can't see each app's traffic.",
                    "ByteWatch", MessageBoxButtons.OK, MessageBoxIcon.Information);
            }
        }

        /// Turns "start with Windows" on or off (ByteWatch already runs as admin here, so no prompt).
        public static bool SetStartWithWindows(bool on)
        {
            try
            {
                string xml = Path.Combine(Path.GetTempPath(), "ByteWatch_task.xml");
                File.WriteAllText(xml, TaskXml(Exe(), WindowsIdentity.GetCurrent().Name, on), Encoding.Unicode);
                int rc = Schtasks("/Create /TN \"" + TaskName + "\" /XML \"" + xml + "\" /F", out _);
                try { File.Delete(xml); } catch { }
                return rc == 0;
            }
            catch { return false; }
        }

        public static void DeleteTask() => Schtasks("/Delete /TN \"" + TaskName + "\" /F", out _);

        static string Esc(string s) => System.Security.SecurityElement.Escape(s);

        static string TaskXml(string exe, string user, bool atLogon) =>
            "<?xml version=\"1.0\" encoding=\"UTF-16\"?>\r\n" +
            "<Task version=\"1.2\" xmlns=\"http://schemas.microsoft.com/windows/2004/02/mit/task\">\r\n" +
            "  <RegistrationInfo><Description>ByteWatch data usage monitor</Description></RegistrationInfo>\r\n" +
            "  <Triggers><LogonTrigger><Enabled>" + (atLogon ? "true" : "false") + "</Enabled><UserId>" + Esc(user) + "</UserId></LogonTrigger></Triggers>\r\n" +
            "  <Principals><Principal id=\"Author\"><UserId>" + Esc(user) + "</UserId><LogonType>InteractiveToken</LogonType><RunLevel>HighestAvailable</RunLevel></Principal></Principals>\r\n" +
            "  <Settings>\r\n" +
            "    <MultipleInstancesPolicy>IgnoreNew</MultipleInstancesPolicy>\r\n" +
            "    <DisallowStartIfOnBatteries>false</DisallowStartIfOnBatteries>\r\n" +
            "    <StopIfGoingOnBatteries>false</StopIfGoingOnBatteries>\r\n" +
            "    <AllowHardTerminate>true</AllowHardTerminate>\r\n" +
            "    <StartWhenAvailable>true</StartWhenAvailable>\r\n" +
            "    <AllowStartOnDemand>true</AllowStartOnDemand>\r\n" +
            "    <Enabled>true</Enabled>\r\n" +
            "    <Hidden>false</Hidden>\r\n" +
            "    <ExecutionTimeLimit>PT0S</ExecutionTimeLimit>\r\n" +
            "    <Priority>5</Priority>\r\n" +
            "  </Settings>\r\n" +
            "  <Actions Context=\"Author\"><Exec><Command>" + Esc(exe) + "</Command><Arguments>--tray</Arguments></Exec></Actions>\r\n" +
            "</Task>\r\n";
    }
}
