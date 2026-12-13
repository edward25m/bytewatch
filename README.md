# ByteWatch

See how much data every app uses: live speed, today, this month, and history kept forever.

* **ByteWatch for Windows** (`ByteWatch.exe`) – live download/upload speed for every app, counted byte by byte
  from Windows' own network events. Block any app from the internet with one switch. Charts per hour, day and
  month, split by network (so you can see what went through your phone's hotspot).
* **ByteWatch for Android** (`ByteWatch.apk`) – live speed for the whole phone, data per app split into
  mobile data and Wi-Fi, and charts going back as far as you've had the app.

Download both from the [latest release](https://github.com/edward25m/bytewatch/releases/latest).

## Installing

**Windows 10/11:** run `ByteWatch.exe`. It installs itself, asks Windows for admin permission once (needed to see
each app's traffic), then starts with Windows and waits near the clock. Closing the window keeps it counting.
If Windows SmartScreen warns about an unknown app, click *More info → Run anyway*.

**Android 10+:** open `ByteWatch.apk` to install it. Then tap *Allow usage access* and switch ByteWatch on, so it
can read Android's per-app data counters. Nothing leaves your phone.

## Good to know

* The laptop counts the data inside each connection (TCP/UDP). Your network provider also counts a few percent of
  packet headers, so its total can be slightly higher.
* Traffic between devices at home (for example PC Remote file transfers) isn't counted unless you switch on
  *Count home-network traffic* in Settings.
* On Android, per-app numbers come from Android itself and refresh every few minutes; the live speed is instant.
* History is stored as one small text file per day: `%LOCALAPPDATA%\ByteWatch\data` on Windows, inside the app on Android.
