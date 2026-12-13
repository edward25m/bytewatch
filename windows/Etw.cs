using System;
using System.Runtime.InteropServices;
using System.Threading;

namespace ByteWatch
{
    /// Reads Windows' own kernel network events (Event Tracing for Windows). Every TCP and UDP send or
    /// receive on the PC is reported with the process id and the number of bytes, live. Needs admin rights.
    sealed class Etw : IDisposable
    {
        public delegate void PacketHandler(int pid, int bytes, bool upload, bool local);
        public event PacketHandler Packet;
        public string Error { get; private set; }
        /// Skip the private session and use Windows' shared kernel session (fallback when the private one stays silent).
        public bool UseSharedSession;
        public bool OnSharedSession => activeName == KernelLoggerName;
        public bool Running { get; private set; }

        const string SessionName = "ByteWatch Kernel Session";
        const string KernelLoggerName = "NT Kernel Logger";
        static readonly Guid SystemTraceControlGuid = new Guid("9e814aad-3204-11d2-9a82-006008a86939");
        static readonly Guid SessionGuid = new Guid("6b3f0f61-4a7d-4f3c-9d0e-b7e5a1c2d901");
        static readonly Guid TcpIpGuid = new Guid("9a280ac0-c8e0-11d1-84e2-00c04fb998a2");
        static readonly Guid UdpIpGuid = new Guid("bf3a50c5-a9c9-4988-a005-2df0b7c80f80");

        const uint EVENT_TRACE_REAL_TIME_MODE = 0x00000100;
        const uint EVENT_TRACE_SYSTEM_LOGGER_MODE = 0x02000000;
        const uint EVENT_TRACE_FLAG_NETWORK_TCPIP = 0x00010000;
        const uint WNODE_FLAG_TRACED_GUID = 0x00020000;
        const uint PROCESS_TRACE_MODE_REAL_TIME = 0x00000100;
        const uint PROCESS_TRACE_MODE_EVENT_RECORD = 0x10000000;
        const uint EVENT_TRACE_CONTROL_STOP = 1;
        const int ERROR_ALREADY_EXISTS = 183;
        const int PropsSize = 120;      // sizeof(EVENT_TRACE_PROPERTIES) on 64-bit Windows
        const int NameBytes = 1024 * 2;
        const int LogfileSize = 448;    // sizeof(EVENT_TRACE_LOGFILEW) on 64-bit Windows
        static readonly ulong InvalidHandle = Environment.Is64BitProcess ? 0xFFFFFFFFFFFFFFFF : 0x00000000FFFFFFFF;

        [UnmanagedFunctionPointer(CallingConvention.StdCall)]
        delegate void EventRecordCallback(IntPtr record);

        [DllImport("advapi32.dll", CharSet = CharSet.Unicode)]
        static extern int StartTraceW(out ulong handle, string name, IntPtr props);
        [DllImport("advapi32.dll", CharSet = CharSet.Unicode)]
        static extern int ControlTraceW(ulong handle, string name, IntPtr props, uint code);
        [DllImport("advapi32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern ulong OpenTraceW(IntPtr logfile);
        [DllImport("advapi32.dll")]
        static extern int ProcessTrace(ulong[] handles, uint count, IntPtr start, IntPtr end);
        [DllImport("advapi32.dll")]
        static extern int CloseTrace(ulong handle);

        string activeName;
        ulong consumer;
        IntPtr namePtr = IntPtr.Zero, logfile = IntPtr.Zero;
        EventRecordCallback callback; // kept alive for the native side
        Thread thread;

        public bool Start()
        {
            Error = null;
            // Windows 8+ lets apps run their own private kernel session; older/odd setups fall back to the shared one.
            if ((UseSharedSession || !StartSession(SessionName, SessionGuid, EVENT_TRACE_SYSTEM_LOGGER_MODE)) &&
                !StartSession(KernelLoggerName, SystemTraceControlGuid, 0))
                return false;

            callback = OnEvent;
            namePtr = Marshal.StringToHGlobalUni(activeName);
            logfile = Marshal.AllocHGlobal(LogfileSize);
            Zero(logfile, LogfileSize);
            Marshal.WriteIntPtr(logfile, 8, namePtr);                                       // LoggerName
            Marshal.WriteInt32(logfile, 28, unchecked((int)(PROCESS_TRACE_MODE_REAL_TIME | PROCESS_TRACE_MODE_EVENT_RECORD)));
            Marshal.WriteIntPtr(logfile, 424, Marshal.GetFunctionPointerForDelegate(callback)); // EventRecordCallback

            consumer = OpenTraceW(logfile);
            if (consumer == InvalidHandle)
            {
                Error = "Couldn't read the network events (error " + Marshal.GetLastWin32Error() + ").";
                StopSession(activeName);
                return false;
            }
            Running = true;
            thread = new Thread(() =>
            {
                try
                {
                    int r = ProcessTrace(new[] { consumer }, 1, IntPtr.Zero, IntPtr.Zero);
                    if (r != 0 && Running) Error = "Live tracking stopped (error " + r + ").";
                }
                catch (Exception ex) { Error = ex.Message; }
                Running = false;
            }) { IsBackground = true, Name = "etw", Priority = ThreadPriority.AboveNormal };
            thread.Start();
            return true;
        }

        bool StartSession(string name, Guid guid, uint extraMode)
        {
            for (int attempt = 0; attempt < 2; attempt++)
            {
                IntPtr p = Props(guid, extraMode);
                try
                {
                    int r = StartTraceW(out ulong h, name, p);
                    if (r == 0) { activeName = name; return true; }
                    if (r == ERROR_ALREADY_EXISTS && attempt == 0) { StopSession(name); continue; } // left over from a crash
                    Error = r == 5 ? "ByteWatch needs to run as administrator to see each app's traffic."
                                   : "Couldn't start live tracking (error " + r + ").";
                    return false;
                }
                finally { Marshal.FreeHGlobal(p); }
            }
            return false;
        }

        static IntPtr Props(Guid guid, uint extraMode)
        {
            int total = PropsSize + NameBytes;
            IntPtr p = Marshal.AllocHGlobal(total);
            Zero(p, total);
            Marshal.WriteInt32(p, 0, total);                                        // Wnode.BufferSize
            Marshal.Copy(guid.ToByteArray(), 0, p + 24, 16);                         // Wnode.Guid
            Marshal.WriteInt32(p, 40, 1);                                            // Wnode.ClientContext = QPC clock
            Marshal.WriteInt32(p, 44, unchecked((int)WNODE_FLAG_TRACED_GUID));      // Wnode.Flags
            Marshal.WriteInt32(p, 48, 64);                                           // BufferSize (KB)
            Marshal.WriteInt32(p, 52, 4);                                            // MinimumBuffers
            Marshal.WriteInt32(p, 56, 32);                                           // MaximumBuffers
            Marshal.WriteInt32(p, 64, unchecked((int)(EVENT_TRACE_REAL_TIME_MODE | extraMode))); // LogFileMode
            Marshal.WriteInt32(p, 68, 1);                                            // FlushTimer: 1 second
            Marshal.WriteInt32(p, 72, unchecked((int)EVENT_TRACE_FLAG_NETWORK_TCPIP)); // EnableFlags
            Marshal.WriteInt32(p, 116, PropsSize);                                   // LoggerNameOffset
            return p;
        }

        static void StopSession(string name)
        {
            IntPtr p = Props(Guid.Empty, 0);
            try { ControlTraceW(0, name, p, EVENT_TRACE_CONTROL_STOP); }
            finally { Marshal.FreeHGlobal(p); }
        }

        static void Zero(IntPtr p, int n)
        {
            var z = new byte[n];
            Marshal.Copy(z, 0, p, n);
        }

        // EVENT_RECORD: ProviderId @24, Opcode @45, UserDataLength @86, UserData @96
        unsafe void OnEvent(IntPtr rec)
        {
            try
            {
                byte* r = (byte*)rec;
                Guid provider = *(Guid*)(r + 24);
                bool tcp = provider == TcpIpGuid;
                if (!tcp && provider != UdpIpGuid) return;
                int opcode = r[45];
                bool v6 = opcode >= 26;
                int baseOp = v6 ? opcode - 16 : opcode;
                if (baseOp != 10 && baseOp != 11) return;   // 10 = send, 11 = receive
                int len = *(ushort*)(r + 86);
                byte* d = *(byte**)(r + 96);
                if (d == null || len < (v6 ? 40 : 16)) return;
                int pid = *(int*)d;
                int size = *(int*)(d + 4);
                if (size <= 0) return;
                bool local = v6 ? IsLocal6(d + 8) && IsLocal6(d + 24) : IsLocal4(d + 8) && IsLocal4(d + 12);
                if (v6 ? IsLoopback6(d + 8) : d[8] == 127) return; // traffic inside this PC never touches the network
                Packet?.Invoke(pid, size, baseOp == 10, local);
            }
            catch { }
        }

        static unsafe bool IsLocal4(byte* a) =>
            a[0] == 10 || a[0] == 127 || (a[0] == 172 && a[1] >= 16 && a[1] <= 31) || (a[0] == 192 && a[1] == 168) ||
            (a[0] == 169 && a[1] == 254) || a[0] >= 224 || (a[0] == 255);

        static unsafe bool IsLoopback6(byte* a)
        {
            for (int i = 0; i < 15; i++) if (a[i] != 0) return false;
            return a[15] == 1;
        }

        static unsafe bool IsLocal6(byte* a) =>
            IsLoopback6(a) || (a[0] == 0xfe && (a[1] & 0xc0) == 0x80) || (a[0] & 0xfe) == 0xfc || a[0] == 0xff;

        public void Dispose()
        {
            Running = false;
            try { if (activeName != null) StopSession(activeName); } catch { }
            try { if (consumer != 0 && consumer != InvalidHandle) CloseTrace(consumer); } catch { }
            thread?.Join(2000);
            if (logfile != IntPtr.Zero) { Marshal.FreeHGlobal(logfile); logfile = IntPtr.Zero; }
            if (namePtr != IntPtr.Zero) { Marshal.FreeHGlobal(namePtr); namePtr = IntPtr.Zero; }
        }
    }
}
