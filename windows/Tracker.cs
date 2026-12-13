using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading;

namespace ByteWatch
{
    sealed class LiveApp
    {
        public AppInfo App;
        public long SecDown, SecUp;        // bytes in the current second
        public long SpeedDown, SpeedUp;    // bytes per second, last full second
        public long TodayDown, TodayUp;    // since midnight
        public DateTime LastActive;
        public long TodayTotal => TodayDown + TodayUp;
    }

    /// Adds up every packet per app, works out live speeds once a second and feeds the history.
    static class Tracker
    {
        static readonly object gate = new object();
        static readonly Dictionary<string, LiveApp> apps = new Dictionary<string, LiveApp>();
        static Etw etw;
        static Timer tick;
        static int ticks;
        static DateTime day = DateTime.Today;
        static long monthBaseDown, monthBaseUp;

        public const int HistorySeconds = 90;
        public static readonly long[] HistDown = new long[HistorySeconds], HistUp = new long[HistorySeconds];
        public static int HistPos;
        public static long SpeedDown, SpeedUp, PeakDown;
        public static bool Live => etw != null && etw.Running;
        public static string Problem => etw?.Error;

        public static void Start()
        {
            lock (gate)
            {
                foreach (var c in Store.Range(Store.Today, Store.Today))
                {
                    var a = For(Apps.Get(c.App));
                    a.TodayDown += c.Down;
                    a.TodayUp += c.Up;
                }
            }
            ComputeMonthBase();
            StartEngine();
            tick = new Timer(_ => Tick(), null, 1000, 1000);
        }

        static long packets, lastPackets, lastNicBytes = -1;
        static bool shared;

        public static bool StartEngine()
        {
            try { etw?.Dispose(); } catch { }
            etw = new Etw { UseSharedSession = shared };
            etw.Packet += OnPacket;
            bool ok = etw.Start();
            if (!ok) Program.Log("engine: " + etw.Error);
            return ok;
        }

        static void ComputeMonthBase()
        {
            var first = new DateTime(DateTime.Today.Year, DateTime.Today.Month, 1);
            long d = 0, u = 0;
            if (first < DateTime.Today)
                foreach (var c in Store.Range(first, DateTime.Today.AddDays(-1))) { d += c.Down; u += c.Up; }
            monthBaseDown = d;
            monthBaseUp = u;
        }

        static LiveApp For(AppInfo info)
        {
            if (!apps.TryGetValue(info.Key, out var a)) apps[info.Key] = a = new LiveApp { App = info };
            return a;
        }

        static void OnPacket(int pid, int bytes, bool upload, bool local)
        {
            Interlocked.Increment(ref packets);
            if (local && !Config.CountLocal) return;
            var info = Apps.ForPid(pid);
            lock (gate)
            {
                var a = For(info);
                if (upload) a.SecUp += bytes; else a.SecDown += bytes;
            }
        }

        static void Tick()
        {
            try
            {
                var now = DateTime.Now;
                string net = Net.Name;
                long totalDown = 0, totalUp = 0;
                bool newDay = false;
                lock (gate)
                {
                    if (now.Date != day)
                    {
                        day = now.Date;
                        newDay = true;
                        foreach (var a in apps.Values) { a.TodayDown = 0; a.TodayUp = 0; }
                    }
                    foreach (var a in apps.Values)
                    {
                        a.SpeedDown = a.SecDown;
                        a.SpeedUp = a.SecUp;
                        if (a.SecDown + a.SecUp > 0)
                        {
                            a.TodayDown += a.SecDown;
                            a.TodayUp += a.SecUp;
                            a.LastActive = now;
                            Store.Add(now, net, a.App.Key, a.SecDown, a.SecUp);
                        }
                        totalDown += a.SecDown;
                        totalUp += a.SecUp;
                        a.SecDown = 0;
                        a.SecUp = 0;
                    }
                    SpeedDown = totalDown;
                    SpeedUp = totalUp;
                    if (totalDown > PeakDown) PeakDown = totalDown;
                    HistPos = (HistPos + 1) % HistorySeconds;
                    HistDown[HistPos] = totalDown;
                    HistUp[HistPos] = totalUp;
                }
                if (newDay) { Store.Save(); ComputeMonthBase(); }
                if (++ticks % 30 == 0) { Store.Save(); Apps.Save(); }
                if (ticks % 20 == 0) HealthCheck();
            }
            catch (Exception ex) { Program.Log("tick: " + ex.Message); }
        }

        /// If the network adapters moved data but no events arrived, the private session isn't working on this PC:
        /// switch to Windows' shared kernel session.
        static void HealthCheck()
        {
            try
            {
                long nic = 0;
                foreach (var n in System.Net.NetworkInformation.NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (n.OperationalStatus != System.Net.NetworkInformation.OperationalStatus.Up ||
                        n.NetworkInterfaceType == System.Net.NetworkInformation.NetworkInterfaceType.Loopback) continue;
                    var st = n.GetIPStatistics();
                    nic += st.BytesReceived + st.BytesSent;
                }
                long p = Interlocked.Read(ref packets);
                if (lastNicBytes >= 0 && Live && !shared && nic - lastNicBytes > 512 * 1024 && p == lastPackets)
                {
                    Program.Log("engine: no events from the private session; switching to the shared kernel session");
                    shared = true;
                    StartEngine();
                }
                lastNicBytes = nic;
                lastPackets = Interlocked.Read(ref packets);
            }
            catch (Exception ex) { Program.Log("health: " + ex.Message); }
        }

        public static List<LiveApp> Snapshot()
        {
            lock (gate)
                return apps.Values.Select(a => new LiveApp
                {
                    App = a.App, SpeedDown = a.SpeedDown, SpeedUp = a.SpeedUp,
                    TodayDown = a.TodayDown, TodayUp = a.TodayUp, LastActive = a.LastActive
                }).ToList();
        }

        public static void Totals(out long todayDown, out long todayUp, out long monthDown, out long monthUp)
        {
            todayDown = todayUp = 0;
            lock (gate) foreach (var a in apps.Values) { todayDown += a.TodayDown; todayUp += a.TodayUp; }
            monthDown = monthBaseDown + todayDown;
            monthUp = monthBaseUp + todayUp;
        }

        public static void Stop()
        {
            try { tick?.Dispose(); } catch { }
            try { etw?.Dispose(); } catch { }
            Store.Save();
            Apps.Save();
        }
    }
}
