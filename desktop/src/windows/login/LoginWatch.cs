using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading.Tasks;

// Runs on the window's UI thread. Only a new authorization (or a manual retry)
// can start a profile request. Reading the private WebView session is local.
internal sealed class LoginWatch
{
    private string attempted;
    private bool reading;
    private bool manual;
    internal bool Closed { get; private set; }
    internal bool Verifying { get; private set; }

    internal async Task CheckAsync(
        bool requested,
        Func<Task<IEnumerable<KeyValuePair<string, string>>>> read,
        Action waiting,
        Func<string, Task> submit)
    {
        if (Closed || Verifying) return;
        manual |= requested;
        if (reading) return;
        reading = true;
        try
        {
            var cookies = await read();
            if (Closed) return;
            var session = new Dictionary<string, string>();
            foreach (var entry in cookies)
            {
                var name = entry.Key;
                if (name != "MUSIC_U" && name != "__csrf" && name != "NMTID") continue;
                if (string.IsNullOrEmpty(entry.Value) || entry.Value.Any(c => c <= ' ' || c == ';')) continue;
                if (!session.ContainsKey(name)) session.Add(name, entry.Value);
            }
            if (!session.TryGetValue("MUSIC_U", out var authorization))
            {
                if (manual) waiting();
                return;
            }
            if (!manual && attempted == authorization) return;
            var value = string.Join("; ", session.Select(c => c.Key + "=" + c.Value));
            if (value.Length > 16384) throw new InvalidOperationException();
            attempted = authorization;
            Verifying = true;
            await submit(value);
        }
        finally
        {
            reading = manual = false;
        }
    }

    internal void Retry() => Verifying = false;

    internal void Close()
    {
        Closed = true;
        attempted = null;
    }
}
