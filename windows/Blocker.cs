using System;
using System.Diagnostics;
using System.IO;

namespace ByteWatch
{
    /// Blocks an app from the internet with a Windows Firewall rule (in and out).
    static class Blocker
    {
        static string RuleName(string path)
        {
            uint h = 2166136261;
            foreach (char c in path.ToLowerInvariant()) { h ^= c; h *= 16777619; }
            return "ByteWatch block - " + Path.GetFileName(path) + " - " + h.ToString("x8");
        }

        public static bool IsBlocked(AppInfo a)
        {
            if (string.IsNullOrEmpty(a.Path)) return false;
            lock (Config.Blocked) return Config.Blocked.Contains(a.Path);
        }

        public static string Set(AppInfo a, bool block)
        {
            if (!a.CanBlock) return "Windows parts can't be blocked: the internet would stop working.";
            if (!Admin.IsElevated()) return "Blocking needs ByteWatch to run as administrator (Settings → Admin mode).";
            string name = RuleName(a.Path);
            Netsh("advfirewall firewall delete rule name=\"" + name + "\"");
            if (block)
            {
                string err = Netsh("advfirewall firewall add rule name=\"" + name + "\" dir=out action=block program=\"" + a.Path + "\" enable=yes profile=any");
                if (err != null) return "Windows Firewall refused: " + err;
                Netsh("advfirewall firewall add rule name=\"" + name + "\" dir=in action=block program=\"" + a.Path + "\" enable=yes profile=any");
                lock (Config.Blocked) Config.Blocked.Add(a.Path);
            }
            else
            {
                lock (Config.Blocked) Config.Blocked.Remove(a.Path);
            }
            Config.Save();
            return null;
        }

        public static void RemoveAll()
        {
            string[] all;
            lock (Config.Blocked) { all = new string[Config.Blocked.Count]; Config.Blocked.CopyTo(all); }
            foreach (var p in all) Netsh("advfirewall firewall delete rule name=\"" + RuleName(p) + "\"");
        }

        /// Runs netsh hidden; returns null when it worked, otherwise its message.
        static string Netsh(string args)
        {
            try
            {
                var psi = new ProcessStartInfo("netsh", args)
                { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true };
                using (var p = Process.Start(psi))
                {
                    string o = p.StandardOutput.ReadToEnd() + p.StandardError.ReadToEnd();
                    p.WaitForExit(10000);
                    return p.ExitCode == 0 ? null : o.Trim();
                }
            }
            catch (Exception ex) { return ex.Message; }
        }
    }
}
