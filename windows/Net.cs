using System;
using System.Diagnostics;
using System.Linq;
using System.Net.NetworkInformation;
using System.Runtime.InteropServices;
using System.Threading;

namespace ByteWatch
{
    /// Which network the laptop is using right now: the Wi-Fi name (e.g. your phone's hotspot) or "Ethernet".
    static class Net
    {
        public static string Name { get; private set; } = "Offline";
        public static string Kind { get; private set; } = "none"; // wifi | wired | other | none
        public static event Action Changed;

        [DllImport("iphlpapi.dll")] static extern int GetBestInterface(uint destAddr, out uint index);

        static Timer timer;
        static int busy;

        public static void Start()
        {
            NetworkChange.NetworkAddressChanged += (s, e) => Refresh();
            NetworkChange.NetworkAvailabilityChanged += (s, e) => Refresh();
            timer = new Timer(_ => Refresh(), null, 0, 60000);
        }

        public static void Refresh()
        {
            if (Interlocked.Exchange(ref busy, 1) == 1) return;
            try
            {
                string name = "Offline", kind = "none";
                NetworkInterface nic = null;
                if (GetBestInterface(0x08080808, out uint idx) == 0)
                {
                    foreach (var n in NetworkInterface.GetAllNetworkInterfaces())
                    {
                        try
                        {
                            var p4 = n.GetIPProperties().GetIPv4Properties();
                            if (p4 != null && p4.Index == idx) { nic = n; break; }
                        }
                        catch { }
                    }
                }
                if (nic == null)
                    nic = NetworkInterface.GetAllNetworkInterfaces().FirstOrDefault(n => n.OperationalStatus == OperationalStatus.Up &&
                          n.NetworkInterfaceType != NetworkInterfaceType.Loopback && n.NetworkInterfaceType != NetworkInterfaceType.Tunnel &&
                          n.GetIPProperties().GatewayAddresses.Count > 0);
                if (nic != null)
                {
                    if (nic.NetworkInterfaceType == NetworkInterfaceType.Wireless80211)
                    {
                        kind = "wifi";
                        name = Ssid(nic.Name) ?? "Wi-Fi";
                    }
                    else if (nic.NetworkInterfaceType == NetworkInterfaceType.Ethernet || nic.NetworkInterfaceType == NetworkInterfaceType.GigabitEthernet)
                    {
                        kind = "wired";
                        name = "Ethernet";
                    }
                    else
                    {
                        kind = "other";
                        name = nic.Name;
                    }
                }
                name = name.Replace('\t', ' ').Trim();
                if (name.Length == 0) name = "Wi-Fi";
                bool changed = name != Name || kind != Kind;
                Name = name;
                Kind = kind;
                if (changed) Changed?.Invoke();
            }
            catch (Exception ex) { Program.Log("net: " + ex.Message); }
            finally { Interlocked.Exchange(ref busy, 0); }
        }

        /// The Wi-Fi name, read from "netsh wlan show interfaces" (works without location permission when run as admin).
        static string Ssid(string adapterName)
        {
            try
            {
                var psi = new ProcessStartInfo("netsh", "wlan show interfaces")
                { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, StandardOutputEncoding = System.Text.Encoding.UTF8 };
                using (var p = Process.Start(psi))
                {
                    string output = p.StandardOutput.ReadToEnd();
                    p.WaitForExit(5000);
                    string current = null, ssid = null, first = null;
                    foreach (var raw in output.Split('\n'))
                    {
                        string line = raw.Trim();
                        int c = line.IndexOf(':');
                        if (c < 0) continue;
                        string k = line.Substring(0, c).Trim(), v = line.Substring(c + 1).Trim();
                        if (k == "Name") current = v;
                        else if (k == "SSID" && v.Length > 0)
                        {
                            if (first == null) first = v;
                            if (string.Equals(current, adapterName, StringComparison.OrdinalIgnoreCase)) ssid = v;
                        }
                    }
                    return ssid ?? first;
                }
            }
            catch { return null; }
        }
    }
}
