using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;

namespace ByteWatch
{
    /// One "app" as ByteWatch shows it: a program file, or a group like Windows services.
    sealed class AppInfo
    {
        public string Key;      // stable id, used in the history files
        public string Name;     // friendly name ("Google Chrome")
        public string Path;     // program file, if there is one
        public bool IsSystem;   // part of Windows: can't be blocked
        Bitmap icon;
        bool iconTried;

        public bool CanBlock => !IsSystem && !string.IsNullOrEmpty(Path) && File.Exists(Path);

        public Bitmap Icon
        {
            get
            {
                if (!iconTried)
                {
                    iconTried = true;
                    try
                    {
                        if (!string.IsNullOrEmpty(Path) && File.Exists(Path))
                            using (var ic = global::System.Drawing.Icon.ExtractAssociatedIcon(Path))
                                if (ic != null) icon = ic.ToBitmap();
                    }
                    catch { }
                }
                return icon;
            }
        }
    }

    /// Turns process ids into apps, and remembers every app ever seen (for the history page).
    static class Apps
    {
        static readonly object gate = new object();
        static readonly Dictionary<string, AppInfo> byKey = new Dictionary<string, AppInfo>(StringComparer.OrdinalIgnoreCase);
        static readonly Dictionary<int, KeyValuePair<AppInfo, DateTime>> byPid = new Dictionary<int, KeyValuePair<AppInfo, DateTime>>();
        static Dictionary<int, List<string>> servicePids;
        static DateTime servicesAt;
        static bool dirty;

        static string FilePath => System.IO.Path.Combine(Config.DataDir, "apps.txt");

        public static void Load()
        {
            try
            {
                if (!File.Exists(FilePath)) return;
                foreach (var line in File.ReadAllLines(FilePath, Encoding.UTF8))
                {
                    var p = line.Split('\t');
                    if (p.Length < 4) continue;
                    byKey[p[0]] = new AppInfo { Key = p[0], Name = p[1], Path = p[2], IsSystem = p[3] == "1" };
                }
            }
            catch (Exception ex) { Program.Log("apps load: " + ex.Message); }
        }

        public static void Save()
        {
            lock (gate)
            {
                if (!dirty) return;
                try
                {
                    var sb = new StringBuilder();
                    foreach (var a in byKey.Values)
                        sb.Append(Clean(a.Key)).Append('\t').Append(Clean(a.Name)).Append('\t').Append(Clean(a.Path)).Append('\t').Append(a.IsSystem ? "1" : "0").Append('\n');
                    Store.WriteAtomic(FilePath, sb.ToString());
                    dirty = false;
                }
                catch (Exception ex) { Program.Log("apps save: " + ex.Message); }
            }
        }

        static string Clean(string s) => (s ?? "").Replace('\t', ' ').Replace('\n', ' ').Replace('\r', ' ');

        public static AppInfo Get(string key)
        {
            lock (gate)
            {
                if (byKey.TryGetValue(key, out var a)) return a;
                return new AppInfo { Key = key, Name = key.StartsWith("file:") ? System.IO.Path.GetFileName(key.Substring(5)) : key };
            }
        }

        public static AppInfo ForPid(int pid)
        {
            lock (gate)
            {
                if (byPid.TryGetValue(pid, out var hit) && (DateTime.UtcNow - hit.Value).TotalSeconds < 60) return hit.Key;
                AppInfo app = Resolve(pid);
                byPid[pid] = new KeyValuePair<AppInfo, DateTime>(app, DateTime.UtcNow);
                if (byPid.Count > 4000) byPid.Clear();
                return app;
            }
        }

        static AppInfo Register(string key, string name, string path, bool system)
        {
            if (byKey.TryGetValue(key, out var a))
            {
                if (string.IsNullOrEmpty(a.Path) && !string.IsNullOrEmpty(path)) { a.Path = path; dirty = true; }
                return a;
            }
            a = new AppInfo { Key = key, Name = name, Path = path, IsSystem = system };
            byKey[key] = a;
            dirty = true;
            return a;
        }

        static AppInfo Resolve(int pid)
        {
            if (pid == 0 || pid == 4 || pid == -1)
                return Register("system", "Windows (system)", "", true);

            string path = Native.ProcessPath(pid);
            if (string.IsNullOrEmpty(path))
                return Register("closed", "Closed or hidden apps", "", true);

            string file = System.IO.Path.GetFileName(path).ToLowerInvariant();
            string winDir = Environment.GetFolderPath(Environment.SpecialFolder.Windows);

            if (file == "svchost.exe")
            {
                var names = ServiceNames(pid);
                if (names.Count > 0)
                {
                    string first = Native.ServiceDisplayName(names[0]) ?? names[0];
                    string label = names.Count == 1 ? first : first + " +" + (names.Count - 1);
                    return Register("svc:" + string.Join(",", names).ToLowerInvariant(), label + " (Windows service)", path, true);
                }
                return Register("svc:other", "Windows services", path, true);
            }

            bool system = path.StartsWith(winDir, StringComparison.OrdinalIgnoreCase) &&
                          (file == "lsass.exe" || file == "services.exe" || file == "wininit.exe" || file == "csrss.exe" || file == "smss.exe");
            return Register("file:" + path.ToLowerInvariant(), FriendlyName(path), path, system);
        }

        static string FriendlyName(string path)
        {
            try
            {
                var v = FileVersionInfo.GetVersionInfo(path);
                string d = (v.FileDescription ?? "").Trim();
                if (d.Length > 1 && d.Length < 60) return d;
                string p = (v.ProductName ?? "").Trim();
                if (p.Length > 1 && p.Length < 60) return p;
            }
            catch { }
            return System.IO.Path.GetFileNameWithoutExtension(path);
        }

        static List<string> ServiceNames(int pid)
        {
            if (servicePids == null || (DateTime.UtcNow - servicesAt).TotalSeconds > 30 || !servicePids.ContainsKey(pid))
            {
                if (servicePids == null || (DateTime.UtcNow - servicesAt).TotalSeconds > 5)
                {
                    servicePids = Native.ServicesByPid();
                    servicesAt = DateTime.UtcNow;
                }
            }
            return servicePids.TryGetValue(pid, out var l) ? l : new List<string>();
        }
    }

    static class Native
    {
        [DllImport("kernel32.dll", SetLastError = true)] static extern IntPtr OpenProcess(uint access, bool inherit, int pid);
        [DllImport("kernel32.dll")] static extern bool CloseHandle(IntPtr h);
        [DllImport("kernel32.dll", CharSet = CharSet.Unicode)] static extern bool QueryFullProcessImageNameW(IntPtr h, int flags, StringBuilder name, ref int size);

        public static string ProcessPath(int pid)
        {
            IntPtr h = OpenProcess(0x1000 /*QUERY_LIMITED_INFORMATION*/, false, pid);
            if (h == IntPtr.Zero) return null;
            try
            {
                var sb = new StringBuilder(1024);
                int n = sb.Capacity;
                return QueryFullProcessImageNameW(h, 0, sb, ref n) ? sb.ToString() : null;
            }
            finally { CloseHandle(h); }
        }

        [DllImport("advapi32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern IntPtr OpenSCManagerW(string machine, string db, uint access);
        [DllImport("advapi32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern bool EnumServicesStatusExW(IntPtr sc, int level, uint type, uint state, IntPtr buf, int bufSize,
            out int needed, out int count, ref int resume, string group);
        [DllImport("advapi32.dll")] static extern bool CloseServiceHandle(IntPtr h);

        static readonly Dictionary<string, string> displayNames = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);

        public static string ServiceDisplayName(string name)
        {
            lock (displayNames) return displayNames.TryGetValue(name, out var d) ? d : null;
        }

        /// pid -> service names running in it (ENUM_SERVICE_STATUS_PROCESSW on 64-bit: 2 pointers + 9 DWORDs = 56 bytes)
        public static Dictionary<int, List<string>> ServicesByPid()
        {
            var map = new Dictionary<int, List<string>>();
            IntPtr sc = OpenSCManagerW(null, null, 0x0004 /*ENUMERATE_SERVICE*/);
            if (sc == IntPtr.Zero) return map;
            IntPtr buf = IntPtr.Zero;
            try
            {
                int resume = 0;
                EnumServicesStatusExW(sc, 0, 0x30 /*WIN32*/, 1 /*ACTIVE*/, IntPtr.Zero, 0, out int needed, out int count, ref resume, null);
                if (needed <= 0) return map;
                int size = needed + 4096;
                buf = Marshal.AllocHGlobal(size);
                resume = 0;
                if (!EnumServicesStatusExW(sc, 0, 0x30, 1, buf, size, out needed, out count, ref resume, null)) return map;
                int stride = IntPtr.Size * 2 + 36 + (IntPtr.Size == 8 ? 4 : 0);
                for (int i = 0; i < count; i++)
                {
                    IntPtr e = buf + i * stride;
                    string name = Marshal.PtrToStringUni(Marshal.ReadIntPtr(e));
                    string display = Marshal.PtrToStringUni(Marshal.ReadIntPtr(e, IntPtr.Size));
                    int pid = Marshal.ReadInt32(e, IntPtr.Size * 2 + 28); // SERVICE_STATUS_PROCESS.dwProcessId
                    if (pid <= 0 || name == null) continue;
                    if (!map.TryGetValue(pid, out var l)) map[pid] = l = new List<string>();
                    l.Add(name);
                    lock (displayNames) displayNames[name] = display ?? name;
                }
            }
            catch (Exception ex) { Program.Log("services: " + ex.Message); }
            finally
            {
                if (buf != IntPtr.Zero) Marshal.FreeHGlobal(buf);
                CloseServiceHandle(sc);
            }
            return map;
        }
    }
}
