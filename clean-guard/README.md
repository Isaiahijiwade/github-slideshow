# CleanGuard

An Android app (Android 10 and later) that blocks adult websites and covers explicit words and pictures inside other apps. Turning it off takes a 30-minute wait.

## What it does

- **Adult sites, in every app and browser.** About 64,000 known sites are blocked. Everything else is looked up through a family-safe DNS server (Cloudflare 1.1.1.3, then CleanBrowsing), which catches many newer ones. Google, Bing and DuckDuckGo are held on SafeSearch.
- **Explicit words** on screen, in web addresses and in search boxes.
- **Explicit pictures and video**, on Android 11 and later. While an app is open, CleanGuard checks the screen every few seconds, or about once a second while it is changing.
- **A cover** hides the screen and pauses sound. You can go home, go back or scroll past.
- **A 30-minute lock.** Tap "Ask to turn off", wait 30 minutes, then you have 10 minutes to turn it off before it locks again. Changing the phone's clock doesn't help. Restarting never shortens the wait.
- **Tamper guard.** While locked, it closes the Settings pages that would switch CleanGuard off or uninstall it.

Screens are checked on the phone and are never saved or sent. Website names that aren't already blocked go to the family-safe DNS server, just as they normally go to your network provider's.

## Install

1. Copy the APK to your phone and open it. Allow installs from that source if asked. If Play Protect or Samsung's Auto Blocker stops it, you have to allow it there.
2. Open CleanGuard and go through **Set up** from top to bottom.
3. If the Accessibility switch is greyed out: tap **Open App info**, then the three dots, then **Allow restricted settings**, and try again.
4. Tap **Turn on protection**.
5. Recommended: in Android's VPN settings, turn on **Always-on VPN** for CleanGuard before you turn protection on. Leave **Block connections without VPN** off, or nothing will load, because CleanGuard only handles website lookups.

## What it can't do

- It can't catch everything. The picture model is right roughly 9 times out of 10 on its authors' own test pictures. Something explicit can show for a second or two before it is covered, and some will be missed.
- Private browser tabs and other windows that forbid screenshots can't be checked for pictures. Site and word checks still work there.
- Only one VPN can run at a time, so another VPN app replaces the site blocker. CleanGuard warns you.
- The word list is English. Add your own words in the app.
- A determined person can still get around it, for example with safe mode or a computer. It is there to slow you down.

If the phone ever becomes hard to use, start it in safe mode and uninstall CleanGuard, or run `adb uninstall app.cleanguard` from a computer.

## Change and build

| To change | Edit |
| --- | --- |
| Length of the wait | `WAIT_MS` in `Lock.kt` (and the wording in `strings.xml`) |
| Words and their weights | `app/src/main/assets/terms.txt` |
| Site list | run `python3 tools/build_blocklist.py` |
| Picture sensitivity | `explicit()` in `ImageModel.kt` |

    ./gradlew testReleaseUnitTest assembleRelease

An update only installs over the old version if it is signed with the same key. Put `cleanguard.jks` and `keystore.properties` in this folder before building. Git ignores both; keep them private.

## Credits

- Picture model: [GantMan/nsfw_model](https://github.com/GantMan/nsfw_model), MIT licence
- Site list: [StevenBlack/hosts](https://github.com/StevenBlack/hosts), MIT licence
- Model runtime: LiteRT, Apache 2.0
