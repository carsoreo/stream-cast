# Stream Cast

Play a stream from a web page on the TV, without Google Cast. Two small apps: a browser for the phone that notices the streams a
page plays, and a player for Android TV that takes them over.

Other casting apps give the TV the link and nothing else. Many streams then fail, for one of three reasons:

| Why it fails | What happens here |
|---|---|
| The site wants what the page sent: Referer, Origin, User-Agent, cookies | The phone sends these along, and the TV uses them for the playlist, the keys and the segments |
| The link runs out after some minutes | The TV says so, the phone loads the page again where nobody sees it and sends the new link |
| The TV itself is refused | The phone passes the stream on |

It is a general tool. It does not touch DRM, logins, captchas or bot checks, and it knows no sites.

| Plays | Does not |
|---|---|
| HLS (`.m3u8`, also under another name), live or not, with AES-128 | Protected streams (DRM): most paid services |
| DASH (`.mpd`) | YouTube and others whose player puts the picture together from pieces of its own. Use their own cast button |
| MP4, WebM and other single files | Players that ask for a playlist without a telling name from inside a worker |

## Use

1. Open **Stream Cast** on the TV. It shows its address and waits. Later it can [open by itself](#open-when-casting).
2. Open a page in **Stream Cast** on the phone, or share one to it, and start the video there.
3. **Play on TV.** The first time, the TV shows a code to type on the phone.

A tap on the title lists all streams that were found. A long press on **Play on TV** chooses another TV. The phone finds the TV by
itself (mDNS); if not, type the address that the TV shows.

A film goes on where it was on the phone. The page's button for the whole screen works too; **Back** leaves it.

There are no tabs. A link that opens a new one opens in place of the page when you tap it. Windows that a page opens by itself are
blocked; **Open** shows the last one after all.

When a page asks you to prove that you are human, do so in the page. Where nothing is found, press play in the page first.

### Open when casting

With this switch on the TV's first screen, **Play on TV** brings Stream Cast up there: from behind another app, and out of standby if the
TV can still be reached then. Nothing else opens it, neither a phone that looks for TVs nor one that is not paired, nor a restart of the TV.
It is off until you switch it on.

Android wants a permission for that, **Display over other apps**. The switch opens the page for it. On a TV without such a page,
use a computer with adb. The second line saves it at once; without it, a restart soon after may lose it.

```sh
adb shell appops set com.carsoreo.streamcast.tv SYSTEM_ALERT_WINDOW allow
adb shell appops write-settings
```

TCL televisions also keep apps from starting with the TV, until

```sh
adb shell cmd appops set com.carsoreo.streamcast.tv APP_AUTO_START allow
```

When the TV was left with Home or switched off, the phone's remote says **Closed on the TV**; **Play on TV** there goes on where it was.

### Subtitles, audio, quality

Where a stream has several: **Up** on the TV remote, or the button with the two sliders on the phone. A choice holds for this stream, also
when a new link takes over.

### Pages with many streams

The **list button** opens the links of a page where nobody sees them, four at a time, and tries the streams it finds there. Those that play
are listed first: tap one to play it on the TV. Dead ones go into one line at the end, **6 without a stream**; a tap on that shows them. A
tap on a link that was not checked yet checks it next. A long press opens the page.

"Plays" means that the playlist, its key and a piece of the picture came with the headers the TV sends, and that a live playlist moves on.
Left out are playlists without a picture behind them, those that stand still, and protected streams.

Pages whose player waits for a tap are tapped: the check presses their play button, never a link or a form. The stream that is on now is
marked **On the TV**. Of a saved page, the links that worked the last time are checked first.

It goes up to three pages down. That does not become thousands of pages, because only links count that the page before did not have: menus
and lists are the same on every page of a site. It also stops at the first stream that plays, takes 12 links behind each link at most, and
150 pages in all. Of a very long page the first 60 links are checked, the others when tapped. Links to addresses at home, and those that
log out or delete something, are never opened by themselves.

The **star** has the saved pages, in two tabs: what is **On now** on all of them, and the pages themselves under **Saved**. There, a tap on one
opens its list right away; a long press opens only the page, renames or removes it, or hides it from **On now**.

### On now

With saved pages, the app starts here: every stream that plays right now on any of them, in one list. A tap plays it on the TV. What was found
the last time is there at once, with its age, and pale until it has been checked again. The rest comes in as it is found.

- **The same thing on several pages is one entry.** The page that worked last goes first. When the TV cannot play that one, or it has not begun
  after 40 seconds, the next page is tried by itself, also with the phone's screen off. A long press shows them all, to choose one or to open the page
- **Topic** groups by what the sites' own headings and links say, such as a league, films or channels; **Page** by saved page. The magnifying
  glass searches titles, topics and pages. A league stands under its sport when one of the pages says which that is
- **Favorites** come first. **Add to favorites** (long press) offers a match itself, or one of its teams wherever it plays. Any other word
  works too, such as a league: search for it and tap the star, or **⋮ > Favorite teams**, where all of them are
- **Hide today** and **Hide for good** (long press) put something away, also a page. Today ends at 5 in the morning. The line **2 hidden** at the
  end has them all; a tap shows one again
- **Soon** has what begins in the next twelve hours, with the time on your clock. Only where a page gives the time in a way that cannot be
  misread: `<time datetime>` with a time zone, or a number of seconds. "19:00" alone may be another country's, so it is left out
- Pages without a stream go into one line at the end. Look there for those that want a login or ask whether you are human: tap one to open it,
  and do what it asks

Two entries become one only when all that is known about them fits: the names of both sides, or a title of at least three words that say
something, and nothing against it, such as another sport, "Women", "U19", "Highlights", another length, or another time on the same page. When
in doubt they stay apart, so the same match may be there twice. "A at B" and "A-B" are a match when it is about sport, or when another page is
sure of it; "FC" may be missing; "LA - NY" needs the same league or time as well. The tests in `OnNowTest` have the rule and its examples.

The app only looks while the list is on the screen: three pages at a time, two of one site. It goes up to three pages down, as above, but
only one when the saved page plays something itself. Pictures and videos are not loaded. What plays is checked again after five minutes,
mostly without opening its page, a saved page after ten, the other pages of an entry after fifteen, and a link without a stream after
twenty. After 480 pages or 200 MB in ten minutes it waits for the next ten. On mobile data it waits until you tap **Check**, and the limit
is 40 MB. While the phone passes a stream on to the TV, it looks for nothing. **Reload** starts from the beginning.

### Export and import

**⋮ > Export pages** makes a small file of the saved pages and the favorites, to share or to save; **⋮ > Import pages** adds what is new in
one. For another phone, or before an app with another key has to be installed anew. There are no cookies in it, nothing about the TV, no
addresses at home, and no keys: of `…/live?token=…` only `…/live` is left, and a page whose address needs its key is left out. The app says
which. Before pages from a file are added, it shows them.

### Quick settings

Android's quick settings can have a tile that shows what is on; a tap opens the remote. Pull them down all the way, tap the pencil, and drag
**Stream Cast** up. On a locked phone it leaves the title out.

### Advertising

Known advertising networks are not loaded, cannot take the browser elsewhere, and their windows are
not even offered. **⋮ > Allow ads on this site** is for one that does not work without; the same place blocks them again.

The names are in `phone/src/main/assets`: `ads.txt`, a short list of our own, and `popupads.txt`, the
[Pop-Up Ads list by HaGeZi](https://github.com/hagezi/dns-blocklists) (72,628 names, version 2026.1223.2245.07), which is under the
[GPL 3.0](https://github.com/hagezi/dns-blocklists/blob/main/LICENSE): whoever passes the app on has to keep to that. For a newer one,
replace the file with `wildcard/popupads-onlydomains.txt` from there and build again.

### Report

**⋮ > Report** says what the app did last: pages, streams found and why the TV refused them, blocked windows, crashes. It stays on the
phone until you share it, and holds no cookies, nothing behind a "?" and no part of an address that looks like a key. **Clear** empties it.

| TV remote | |
|---|---|
| OK | Pause, play |
| Left, right | 10 seconds back, on |
| Up | Subtitles, audio, quality |
| Down | Back to live |
| Back | Close the panel; stop; with a code on the screen, send that away |

Without **Open when casting**, the TV can be found for as long as its app is open, and it keeps the screen on for half an hour while it
waits. After Home or standby the stream is still there for two hours, paused where it was. When Android closes the phone app, the remote
is back the next time it is opened.

## Build

Java 17 and the Android SDK (platform 34). The path of the SDK goes into `local.properties` as `sdk.dir=…`.

```sh
./gradlew assembleRelease
adb install phone/build/outputs/apk/release/phone-release.apk
adb install tv/build/outputs/apk/release/tv-release.apk
```

Both are signed with the debug key of the computer that builds them. That is fine for your own devices. For a download that others install,
it is not: only this one computer can then build an update that installs over it, the password of such a key is known to everybody, and
nobody can see from the signature who made the app. What that needs, once:

1. A key of its own: `keytool -genkeypair -v -keystore streamcast.jks -alias streamcast -keyalg RSA -keysize 4096 -validity 10000`
2. A copy of that file and its password in a safe place, never in the repository. Without them there are no more updates
3. In both `build.gradle`, a `signingConfigs` entry that reads path and passwords from `~/.gradle/gradle.properties`, in place of
   `signingConfigs.debug`
4. The fingerprint next to the download: `apksigner verify --print-certs phone-release.apk`

An app with another key does not install over one with the old key. It has to be removed first, and the saved pages and pairings go with it:
export the pages before, import them after, and pair again.

| | Package | Android |
|---|---|---|
| `phone/` | `com.carsoreo.streamcast.phone` | 8 or newer |
| `tv/` | `com.carsoreo.streamcast.tv` | 8 or newer |
| `link/` | plain Java, in both apps: finding streams, headers, protocol, pairing, relay, what to do after an error | |

## Tests

```sh
python tests/server/server.py            # once, makes the test clip; needs ffmpeg
python -m unittest discover -s tests/server
./gradlew :link:test testReleaseUnitTest       # about five minutes
./gradlew :phone:testReleaseUnitTest --tests '*NowListTest' -Dshots=/some/folder       # draws the list
```

The Gradle tests start the test server themselves and are skipped without Python or the clip. In `tv/` the real ExoPlayer plays
from it, with stand-ins for the decoders; one test pauses for 75 seconds.

### Test server

`tests/server/server.py` is a site whose streams refuse everybody who does not send the right Referer, Origin, User-Agent and
cookie. Open `http://<computer>:8080` in the phone app.

| Page | |
|---|---|
| Live | Sliding window, two qualities |
| Live, encrypted | AES-128, the key behind the same check |
| Live, address without .m3u8 | Found by the content type |
| Live, only for the device that opened the page | The TV is refused: has to go through the phone |
| Video, HLS / DASH / MP4 | One minute |
| Several subtitles, sounds, qualities | HLS, live and not, and DASH |
| Pop-ups | A link to a new tab, one to advertising, a window by a tap, one by itself |
| Video tag without `.m3u8`, one quality missing, playlist that calls itself a style sheet | What other finders miss |
| Ways to a player | Players that wait for a tap or two, sit in frames, or hide their playlist |
| Hub | Links to all of these, some dead or protected ones, and one that leads past advertising to a stream three pages down |
| Many sites | Forty hubs with the same matches and films, each in words of its own, for **On now**. Some links are dead, and every tenth site asks whether you are human |
| Timetable 1, 2 | Matches that begin 4 minutes and more after the server has started, and streams that only play from then on |

`--expires 60` lets links run out after a minute, `--refuse-with 410` changes what they answer then, `--window 3` makes the live
window shorter. The server prints every request and why it was refused, without cookies or tokens.

## Protocol

HTTP and JSON on the home network. The TV listens on port 47810 and is announced as `_streamcast._tcp`. The phone asks, the TV
only answers.

| Request | Body | Answer |
|---|---|---|
| `GET /hello?nonce=…` | | `app`, `protocol` (1), `id`, `name`, `proofs` |
| `POST /pair/start` | | Shows a code on the TV for two minutes |
| `POST /pair` | `code` | `token` |
| `POST /play` * | `stream`, `again`, `relayed` | |
| `POST /command` * | `do`: `pause` `resume` `stop` `live` `seek` `nolink` `choose`; `ms` for `seek`, `kind` and `id` for `choose` | |
| `GET /state?after=7&wait=25` * | | The state, at once or when it is no longer version 7, after 25 seconds at the latest |

\* with `Authorization: Bearer <token>`

`proofs` has one entry for every phone the TV knows: HMAC-SHA256 over the nonce, with the SHA-256 of that phone's token as the key,
both in Base64 for addresses. The phone sends its token only after it has found its own proof there.

`stream`:

```json
{
  "id": "4f1c…",
  "url": "https://cdn.example/live/master.m3u8?token=…",
  "kind": "HLS",
  "title": "Title of the page",
  "headers": {"Referer": "https://page.example/", "Origin": "https://page.example", "User-Agent": "…"},
  "hosts": {"https://cdn.example": {"Cookie": "…"}}
}
```

`kind` is `HLS`, `DASH` or `FILE`. `headers` go with every request, those in `hosts` only to that host. `again` means the same
stream with a new link: the TV goes on where it was.

State: `version`, `state` (`idle` `loading` `playing` `paused` `error`), `id`, `title`, `error`, `live`, `behindMs`, `positionMs`,
`durationMs` (−1 when not known), `relayed`, `away`, `choices`, and `need`. When a link is refused with 401, 403, 404 or 410, `need` holds `number`,
`status` and `playedMs`, until the phone sends `/play` with `again`, or `nolink`. The phone then

- loads the page again when the link had played, or was older than 90 seconds
- passes the stream on itself when a young link was refused at once: then it is the TV that the site refuses
- gives up after three new links in a row that did not play for 20 seconds

`away` means that the app on the TV was left and keeps the stream. Then `/play` brings it back, `again` only leaves a new link there, and of
the commands only `stop` works.

`choices` holds what there is more than one of, with the TV's own words for it:

```json
[{"kind": "subtitles", "now": "off", "options": [{"id": "off", "name": "Off"}, {"id": "…", "name": "English"}]}]
```

`kind` is `subtitles`, `audio` or `quality`; without a choice of its own, quality is `auto`.

Errors have a status and one word: 400 `json` `stream` `command`, 403 `pair` `code` `browser`, 404 `path`, 409 `stopped` (the stream
with this `id` is no longer on) `closed` (the app would have to be on the screen), 429 `wait`.

`away`, `choices`, `choose` and `closed` are new in 1.1. The phone app and the TV app of 1.0 work with those of 1.1, without what is new.
1.2 and 1.3 change nothing here: their phone app goes with the TV app of 1.0 or newer.

## Safety

- Only private addresses are answered, and the phone connects to no others
- Without a token nobody can start or stop anything, or see what is on. The TV keeps hashes of the tokens; **Forget phones** deletes them
- With **Open when casting** the TV listens all the time, under the same rules. Only `/play` with a token opens the app. Pairing needs the
  app on the screen
- Five wrong codes lock pairing for a minute, then two, up to an hour. **Back** on the TV sends a code away, and no new one comes for a minute
- Requests from pages in a browser are refused
- What is on the TV is kept on the phone with its cookies, for twelve hours at most, until it is stopped
- **On now** keeps titles and the addresses of pages on the phone, no streams and no cookies: live ones for twelve hours, videos for a week
- A file with saved pages goes through the same sieve on its way in: nothing at home, no keys, web addresses only
- Cookies only go to the host they are for, also after a redirect. Neither app writes to the system log; the phone's own report holds no cookies or keys
- The relay on the phone has a secret address, runs only while it is needed, and passes on only the hosts that the stream names. Only the
  sites of the stream and its page get the browser's cookies
- One device can hold 12 connections, and a request has 10 seconds

Between phone and TV nothing is encrypted: somebody who can read or change what goes through your Wi-Fi can get the cookies of the
stream and the token.

## Not there yet

- **On now** knows a topic only from headings that are headings in the page, and a start time only from those that name their time zone
- Two teams of the same two towns can still be one entry when neither page says which sport it is
- Out of standby the app only opens when the TV keeps its network on; many have a setting for that
- The list misses links that are not links but scripts, and lists in a frame of another site
- Captions inside the picture (CEA-608) that a playlist does not mention are offered as soon as the first words have come
- When a link runs out on a page with several players that wait for a tap, there is no new one: pressing the wrong one would switch the
  channel
- On Android 14 and newer, the stream may stutter on its way through the phone while the phone's screen is off: Android no longer keeps
  the Wi-Fi at full speed then
- HLS playlists with variables (`EXT-X-DEFINE`) do not go through the relay
- DRM: *Protected stream*

## Support

If this saved you some time, you can buy me a coffee. It stays free either way.

[![Buy me a coffee](https://img.shields.io/badge/Buy_me_a_coffee-187542?style=for-the-badge&logo=buymeacoffee&logoColor=white)](https://buymeacoffee.com/carsore)

## License

[GPL 3.0](LICENSE), as the advertising list in the phone app is under it too. The font Inter is under the SIL Open Font License, see
`FONT-LICENSE-OFL.txt`. Only cast what you are allowed to watch.
