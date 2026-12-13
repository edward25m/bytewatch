using System;
using System.Collections.Generic;
using System.Web.Script.Serialization;

namespace ByteWatch
{
    static class Json
    {
        static readonly JavaScriptSerializer Ser = new JavaScriptSerializer { MaxJsonLength = int.MaxValue };

        public static Dictionary<string, object> Parse(string s) => Ser.Deserialize<Dictionary<string, object>>(s);

        public static string S(this Dictionary<string, object> d, string k, string def = "")
            => d.TryGetValue(k, out var v) && v != null ? Convert.ToString(v, System.Globalization.CultureInfo.InvariantCulture) : def;
        public static long L(this Dictionary<string, object> d, string k, long def = 0)
            => d.TryGetValue(k, out var v) && v != null ? Convert.ToInt64(v, System.Globalization.CultureInfo.InvariantCulture) : def;
        public static List<object> A(this Dictionary<string, object> d, string k)
        {
            if (d.TryGetValue(k, out var v) && v is System.Collections.IEnumerable e && !(v is string))
            {
                var l = new List<object>();
                foreach (var x in e) l.Add(x);
                return l;
            }
            return new List<object>();
        }
    }
}
