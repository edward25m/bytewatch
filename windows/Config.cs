using System;
using System.Collections.Generic;
using System.IO;
using System.Text;

namespace ByteWatch
{
    /// Settings, saved as simple "key=value" lines next to the usage history.
    static class Config
    {
        public static string Dir => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "ByteWatch");
        public static string DataDir => Path.Combine(Dir, "data");
        static string FilePath => Path.Combine(Dir, "settings.txt");

        public static bool CountLocal;          // count traffic inside the home network (e.g. phone <-> PC transfers)
        public static bool AutoUpdateCheck = true;
        public static string Theme = "system";  // system | light | dark
        public static HashSet<string> Blocked = new HashSet<string>(StringComparer.OrdinalIgnoreCase); // program paths

        public static void Load()
        {
            try
            {
                Directory.CreateDirectory(DataDir);
                if (!File.Exists(FilePath)) return;
                foreach (var line in File.ReadAllLines(FilePath, Encoding.UTF8))
                {
                    int i = line.IndexOf('=');
                    if (i <= 0) continue;
                    string k = line.Substring(0, i), v = line.Substring(i + 1);
                    switch (k)
                    {
                        case "countLocal": CountLocal = v == "1"; break;
                        case "autoUpdate": AutoUpdateCheck = v != "0"; break;
                        case "theme": Theme = v; break;
                        case "blocked": if (v.Length > 0) Blocked.Add(v); break;
                    }
                }
            }
            catch (Exception ex) { Program.Log("config load: " + ex.Message); }
        }

        public static void Save()
        {
            try
            {
                var sb = new StringBuilder();
                sb.Append("countLocal=").Append(CountLocal ? "1" : "0").Append('\n');
                sb.Append("autoUpdate=").Append(AutoUpdateCheck ? "1" : "0").Append('\n');
                sb.Append("theme=").Append(Theme).Append('\n');
                lock (Blocked) foreach (var b in Blocked) sb.Append("blocked=").Append(b).Append('\n');
                Store.WriteAtomic(FilePath, sb.ToString());
            }
            catch (Exception ex) { Program.Log("config save: " + ex.Message); }
        }
    }
}
