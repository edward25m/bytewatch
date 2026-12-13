using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text;

namespace ByteWatch
{
    /// One line of history: bytes an app used in one hour on one network.
    sealed class Cell
    {
        public DateTime Day;
        public int Hour;
        public string Net;
        public string App;
        public long Down, Up;
        public long Total => Down + Up;
    }

    /// Usage history, kept forever: one small text file per day (data\2026-12-13.txt).
    static class Store
    {
        static readonly object gate = new object();
        static readonly Dictionary<string, Cell> today = new Dictionary<string, Cell>();
        static readonly Dictionary<DateTime, List<Cell>> pastCache = new Dictionary<DateTime, List<Cell>>();
        public static DateTime Today { get; private set; } = DateTime.Today;
        static bool dirty;

        static string DayFile(DateTime d) => Path.Combine(Config.DataDir, d.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture) + ".txt");

        public static void Init()
        {
            Directory.CreateDirectory(Config.DataDir);
            lock (gate)
            {
                Today = DateTime.Today;
                today.Clear();
                foreach (var c in Read(Today)) today[Key(c.Hour, c.Net, c.App)] = c;
            }
        }

        static string Key(int h, string net, string app) => h + "\t" + net + "\t" + app;

        public static void Add(DateTime now, string net, string app, long down, long up)
        {
            lock (gate)
            {
                if (now.Date != Today) RollOver(now.Date);
                string k = Key(now.Hour, net, app);
                if (!today.TryGetValue(k, out var c))
                    today[k] = c = new Cell { Day = Today, Hour = now.Hour, Net = net, App = app };
                c.Down += down;
                c.Up += up;
                dirty = true;
            }
        }

        static void RollOver(DateTime newDay)
        {
            SaveLocked();
            var done = today.Values.ToList();
            pastCache[Today] = done;
            today.Clear();
            Today = newDay;
        }

        public static void Save() { lock (gate) SaveLocked(); }

        static void SaveLocked()
        {
            if (!dirty) return;
            try
            {
                var sb = new StringBuilder();
                foreach (var c in today.Values)
                    sb.Append(c.Hour).Append('\t').Append(c.Net).Append('\t').Append(c.App).Append('\t')
                      .Append(c.Down).Append('\t').Append(c.Up).Append('\n');
                WriteAtomic(DayFile(Today), sb.ToString());
                dirty = false;
            }
            catch (Exception ex) { Program.Log("store save: " + ex.Message); }
        }

        public static void WriteAtomic(string path, string text)
        {
            Directory.CreateDirectory(Path.GetDirectoryName(path));
            string tmp = path + ".tmp";
            File.WriteAllText(tmp, text, new UTF8Encoding(false));
            if (File.Exists(path)) File.Replace(tmp, path, null, true);
            else File.Move(tmp, path);
        }

        static List<Cell> Read(DateTime d)
        {
            var list = new List<Cell>();
            try
            {
                string f = DayFile(d);
                if (!File.Exists(f)) return list;
                foreach (var line in File.ReadAllLines(f, Encoding.UTF8))
                {
                    var p = line.Split('\t');
                    if (p.Length < 5) continue;
                    if (!int.TryParse(p[0], out int h) || !long.TryParse(p[3], out long dn) || !long.TryParse(p[4], out long up)) continue;
                    list.Add(new Cell { Day = d, Hour = h, Net = p[1], App = p[2], Down = dn, Up = up });
                }
            }
            catch (Exception ex) { Program.Log("store read: " + ex.Message); }
            return list;
        }

        /// Every hour-cell between two days (inclusive).
        public static List<Cell> Range(DateTime from, DateTime to)
        {
            var result = new List<Cell>();
            lock (gate)
            {
                for (var d = from.Date; d <= to.Date; d = d.AddDays(1))
                {
                    if (d == Today) { result.AddRange(today.Values.Select(Copy)); continue; }
                    if (d > Today) break;
                    if (!pastCache.TryGetValue(d, out var l))
                    {
                        l = Read(d);
                        pastCache[d] = l;
                    }
                    result.AddRange(l);
                }
            }
            return result;
        }

        static Cell Copy(Cell c) => new Cell { Day = c.Day, Hour = c.Hour, Net = c.Net, App = c.App, Down = c.Down, Up = c.Up };

        public static DateTime FirstDay()
        {
            try
            {
                DateTime best = Today;
                foreach (var f in Directory.GetFiles(Config.DataDir, "????-??-??.txt"))
                    if (DateTime.TryParseExact(Path.GetFileNameWithoutExtension(f), "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out var d) && d < best)
                        best = d;
                return best;
            }
            catch { return Today; }
        }

        public static List<string> Networks()
        {
            var set = new HashSet<string>();
            foreach (var c in Range(FirstDay(), Today)) set.Add(c.Net);
            return set.OrderBy(s => s).ToList();
        }
    }
}
