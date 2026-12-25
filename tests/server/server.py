"""A site with streams that refuse everybody who does not send what the page sent.

    python server.py                       pages on port 8080, streams on 8081
    python server.py --expires 60          links run out after a minute
    python server.py --refuse-with 410     what a link that ran out answers
    python server.py --window 4            segments in the live playlist

Needs ffmpeg once, to make the clip in media/.
"""
import argparse, base64, hashlib, hmac, html, http.server, json, os, secrets, shutil, subprocess, threading, time, urllib.parse

HERE = os.path.dirname(os.path.abspath(__file__))
SEGMENT = 2          # seconds
CLIP = 60
KEY = bytes(range(16))
# What a site with Widevine puts into its playlist: a box with the name of the system and next to nothing in it.
PSSH = base64.b64encode(bytes.fromhex("00000022" "70737368" "00000000" "edef8ba979d64acea3c827dcd51d21ed" "00000002" "0801")).decode()
IV = "0x" + "0123456789abcdef" * 2
TYPES = {"m3u8": "application/vnd.apple.mpegurl", "mpd": "application/dash+xml", "m4s": "video/iso.segment", "ts": "video/mp2t", "mp4": "video/mp4", "key": "application/octet-stream", "vtt": "text/vtt"}
MODES = {
    "live": "Live",
    "aes": "Live, encrypted (AES-128)",
    "vod": "Video, HLS",
    "dash": "Video, DASH",
    "file": "Video, MP4",
    "hidden": "Live, address without .m3u8",
    "bound": "Live, only for the device that opened the page",
    "gone": "Over: a playlist without its segments",
    "frozen": "Over: a playlist that stands still",
    "page": "Over: a page in place of the segments",
    "drm": "Live, protected",
    "hole": "Live, one quality is missing",
    "tag": "Video, HLS in a plain video tag",
    "bare": "Video, HLS in a video tag, address without .m3u8",
    "disguised": "Live, playlist that calls itself a style sheet",
    "choice": "Video, HLS with subtitles, two sounds and three qualities",
    "choice-live": "Live, two sounds and two qualities",
    "choice-dash": "Video, DASH with two sounds and three qualities",
}
# Pages that do not ask for their stream by themselves, or not in the usual way: name -> (title, mode of the stream)
WAYS = {
    "tap": ("Player comes after a tap", "live"),
    "tap-tag": ("Video tag that waits for a tap", "tag"),
    "tap-twice": ("Two taps, in a frame of its own", "live"),
    "srcdoc": ("Player written into a frame", "live"),
    "worker": ("Playlist asked for by a worker", "hidden"),
    "inline": ("Playlist written in the page", "vod"),
    "redirect": ("Video, MP4 behind a redirect", "file"),
}


MEDIA = "2"          # changes with what make_media makes
SOUNDS = {"cen": ("English", "en"), "cde": ("Deutsch", "de")}
SUBTITLES = {"en": "English", "de": "Deutsch", "fr": "Français"}


def make_media(folder):
    """A test picture with a clock, silent: fMP4 in two sizes, TS with AES-128, DASH and one MP4; picture, sounds and subtitles one by one."""
    done = os.path.join(folder, "done")
    if os.path.exists(done):
        with open(done) as f:
            if f.read() == MEDIA:
                return
    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        raise SystemExit("ffmpeg is missing: it makes the test clip.")
    shutil.rmtree(folder, ignore_errors=True)
    for name in ("360", "180", "aes", "dash", "c720", "c360", "c180", "cs", "cdash", *SOUNDS):
        os.makedirs(os.path.join(folder, name))
    with open(os.path.join(folder, "aes.bin"), "wb") as f:
        f.write(KEY)
    with open(os.path.join(folder, "aes.txt"), "w", newline="\n") as f:
        f.write("enc.key\naes.bin\n" + IV[2:] + "\n")

    def run(*args):
        subprocess.run([ffmpeg, "-v", "error", "-y", *args], cwd=folder, check=True, stdin=subprocess.DEVNULL)

    run("-f", "lavfi", "-i", "testsrc2=size=640x360:rate=25", "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo", "-t", str(CLIP),
        "-c:v", "libx264", "-preset", "veryfast", "-profile:v", "main", "-pix_fmt", "yuv420p", "-b:v", "700k", "-g", str(25 * SEGMENT), "-keyint_min", str(25 * SEGMENT),
        "-sc_threshold", "0", "-bf", "0", "-c:a", "aac", "-b:a", "96k", "-ac", "2", "-movflags", "+faststart", "clip.mp4")
    hls = ["-f", "hls", "-hls_time", str(SEGMENT), "-hls_playlist_type", "vod"]
    fmp4 = [*hls, "-hls_segment_type", "fmp4", "-hls_fmp4_init_filename", "init.mp4"]
    run("-i", "clip.mp4", "-c", "copy", *fmp4, "-hls_segment_filename", "360/%d.m4s", "360/list.m3u8")
    run("-i", "clip.mp4", "-vf", "scale=320:180", "-c:v", "libx264", "-preset", "veryfast", "-profile:v", "main", "-b:v", "200k", "-g", str(25 * SEGMENT), "-keyint_min", str(25 * SEGMENT),
        "-sc_threshold", "0", "-bf", "0", "-c:a", "copy", *fmp4, "-hls_segment_filename", "180/%d.m4s", "180/list.m3u8")
    run("-i", "clip.mp4", "-c", "copy", *hls, "-hls_key_info_file", "aes.txt", "-hls_segment_filename", "aes/%d.ts", "aes/list.m3u8")
    run("-i", "clip.mp4", "-c", "copy", "-f", "dash", "-seg_duration", str(SEGMENT), "dash/list.mpd")
    sizes = {"c720": ("1280:720", "2000k"), "c360": ("640:360", "700k"), "c180": ("320:180", "200k")}
    for name, (size, bits) in sizes.items():
        run("-f", "lavfi", "-i", "testsrc2=size=1280x720:rate=25", "-t", str(CLIP), "-vf", f"scale={size}", "-c:v", "libx264", "-preset", "veryfast", "-profile:v", "high", "-pix_fmt", "yuv420p",
            "-b:v", bits, "-g", str(25 * SEGMENT), "-keyint_min", str(25 * SEGMENT), "-sc_threshold", "0", "-bf", "0", *fmp4, "-hls_segment_filename", f"{name}/%d.m4s", f"{name}/list.m3u8")
    for name in SOUNDS:
        run("-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo", "-t", str(CLIP), "-c:a", "aac", "-b:a", "96k", *fmp4, "-hls_segment_filename", f"{name}/%d.m4s", f"{name}/list.m3u8")
    for language, name in SUBTITLES.items():
        with open(os.path.join(folder, "cs", language + ".vtt"), "w", encoding="utf8", newline="\n") as f:
            f.write("WEBVTT\n\n" + "\n".join(f"00:{s // 60:02}:{s % 60:02}.000 --> 00:{s // 60:02}:{s % 60:02}.900\n{name} {s}\n" for s in range(CLIP)))
        with open(os.path.join(folder, "cs", language + ".m3u8"), "w", newline="\n") as f:
            f.write(f"#EXTM3U\n#EXT-X-TARGETDURATION:{CLIP}\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXTINF:{CLIP}.0,\n{language}.vtt\n#EXT-X-ENDLIST\n")
    parts = [os.path.join(folder, name, "list.m3u8") for name in (*sizes, *SOUNDS)]
    run(*(a for part in parts for a in ("-i", part)), *(a for i in range(len(parts)) for a in ("-map", str(i))), "-c", "copy",
        *(a for i, (_, language) in enumerate(SOUNDS.values()) for a in (f"-metadata:s:a:{i}", "language=" + language)),
        "-f", "dash", "-seg_duration", str(SEGMENT), "-adaptation_sets", "id=0,streams=v id=1,streams=3 id=2,streams=4", "cdash/list.mpd")
    with open(done, "w") as f:
        f.write(MEDIA)


class Site:
    """Who may watch what, and until when. Knows nothing about HTTP."""

    def __init__(self, media, expires=120, refuse_with=403, window=6, page_port=8080, clock=time.time):
        self.media, self.expires, self.refuse_with, self.window, self.page_port, self.clock = media, expires, refuse_with, window, page_port, clock
        self.secret = secrets.token_bytes(16)
        self.visitors = {}          # cookie -> (User-Agent, address)
        self.count = CLIP // SEGMENT
        self.begun = clock()
        self.start = self.begun - 1000 * SEGMENT

    def visit(self, cookie, agent, address):
        if cookie not in self.visitors:
            cookie = secrets.token_hex(8)
        self.visitors[cookie] = (agent, address)
        return cookie

    def sign(self, cookie, mode, until):
        return hmac.new(self.secret, f"{cookie} {mode} {until}".encode(), hashlib.sha256).hexdigest()[:24]

    def link(self, cookie, mode):
        until = int((self.clock() + self.expires) * 1000)
        name = {"file": "clip.mp4", "dash": "dash/list.mpd", "choice-dash": "cdash/list.mpd", "hidden": "watch", "bare": "watch", "disguised": "style.css"}.get(mode, "master.m3u8")
        return f"/s/{until}-{self.sign(cookie, mode, until)}/{mode}/{name}"

    def refusal(self, token, mode, headers, address):
        """Why this request is refused, as (status, word), or None."""
        cookies = dict(p.strip().split("=", 1) for p in headers.get("Cookie", "").split(";") if "=" in p)
        cookie = cookies.get("seat", "")
        page = f"http://{headers.get('Host', '').rsplit(':', 1)[0]}:{self.page_port}"
        if cookie not in self.visitors:
            return 403, "cookie"
        if headers.get("User-Agent") != self.visitors[cookie][0]:
            return 403, "user-agent"
        if not headers.get("Referer", "").startswith(page + "/"):
            return 403, "referer"
        if mode not in ("file", "tag", "bare") and headers.get("Origin") != page:          # a video tag sends none for a plain file
            return 403, "origin"
        if mode == "bound" and address != self.visitors[cookie][1]:
            return 403, "address"
        until, _, signature = token.partition("-")
        if not until.isdigit() or not hmac.compare_digest(signature, self.sign(cookie, mode, until)):
            return 403, "signature"
        if self.clock() * 1000 > int(until):
            return self.refuse_with, "ran out"
        return None

    def live(self, folder, extension, frozen=False):
        """The last few segments of a clip that starts over for ever."""
        newest = 900 if frozen else int((self.clock() - self.start) / SEGMENT) - 1
        first = newest - self.window + 1
        lines = ["#EXTM3U", "#EXT-X-VERSION:7", f"#EXT-X-TARGETDURATION:{SEGMENT}", f"#EXT-X-MEDIA-SEQUENCE:{first}", f"#EXT-X-DISCONTINUITY-SEQUENCE:{(first - 1) // self.count}"]
        if folder == "aes":
            lines.append(f'#EXT-X-KEY:METHOD=AES-128,URI="enc.key",IV={IV}')
        else:
            lines.append('#EXT-X-MAP:URI="init.mp4"')
        for n in range(first, newest + 1):
            if n % self.count == 0:
                lines.append("#EXT-X-DISCONTINUITY")
            lines += [f"#EXTINF:{SEGMENT}.0,", f"{n}.{extension}"]
        return "\n".join(lines) + "\n"

    def segment(self, name):
        """The file for a live segment, or None when it is no longer, or not yet, there."""
        number = name.split(".")[0]
        newest = int((self.clock() - self.start) / SEGMENT) - 1
        if not number.isdigit() or not newest - self.window - 3 < int(number) <= newest:
            return None
        return f"{int(number) % self.count}.{name.split('.')[1]}"

    def answer(self, mode, path):
        """(content type, text or file) for a path below a link, or None."""
        kind = TYPES.get(path.rsplit(".", 1)[-1], "application/octet-stream")
        if mode == "file":
            return ("video/mp4", "clip.mp4") if path == "clip.mp4" else None
        if path == "watch" and mode in ("hidden", "bare") or path == "style.css" and mode == "disguised" or path == "master.m3u8":
            if mode in ("choice", "choice-live"):
                video = mode == "choice"
                more = ',AUDIO="sound"' + (',SUBTITLES="text"' if video else "")
                lines = ["#EXTM3U", *(f'#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="sound",NAME="{n}",LANGUAGE="{l}",DEFAULT={"YES" if l == "en" else "NO"},AUTOSELECT=YES,CHANNELS="2",URI="{f}/list.m3u8"' for f, (n, l) in SOUNDS.items())]
                if video:
                    lines += [f'#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="text",NAME="{n}",LANGUAGE="{l}",AUTOSELECT=YES,URI="cs/{l}.m3u8"' for l, n in SUBTITLES.items()]
                    lines += ['#EXT-X-STREAM-INF:BANDWIDTH=2400000,RESOLUTION=1280x720,CODECS="avc1.64001f,mp4a.40.2"' + more, "c720/list.m3u8"]
                lines += ['#EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=640x360,CODECS="avc1.64001e,mp4a.40.2"' + more, "c360/list.m3u8",
                          '#EXT-X-STREAM-INF:BANDWIDTH=350000,RESOLUTION=320x180,CODECS="avc1.64000d,mp4a.40.2"' + more, "c180/list.m3u8"]
            elif mode == "aes":
                lines = ["#EXTM3U", '#EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=640x360,CODECS="avc1.4d401e,mp4a.40.2"', "aes/list.m3u8"]
            else:
                missing = ['#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360,CODECS="avc1.4d401e,mp4a.40.2"', "720/list.m3u8"] if mode == "hole" else []
                lines = ["#EXTM3U", *missing, '#EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=640x360,CODECS="avc1.4d401e,mp4a.40.2"', "360/list.m3u8",
                         '#EXT-X-STREAM-INF:BANDWIDTH=350000,RESOLUTION=320x180,CODECS="avc1.4d400d,mp4a.40.2"', "180/list.m3u8"]
            return "text/css" if mode == "disguised" else TYPES["m3u8"], "\n".join(lines) + "\n"
        folder, _, name = path.partition("/")
        if folder not in ("360", "180", "aes", "dash", "c720", "c360", "c180", "cs", "cdash", *SOUNDS) or not name or "/" in name or "\\" in name or ".." in name:
            return None
        if name == "enc.key":
            return kind, KEY
        if folder in ("aes", "dash", "cs", "cdash") or mode in ("vod", "tag", "bare", "choice"):
            stored = f"{folder}/{name}"
            if folder != "aes":
                return kind, stored
        if name == "list.m3u8":
            text = self.live(folder, "ts" if folder == "aes" else "m4s", mode == "frozen")
            return kind, text.replace("#EXT-X-MAP", '#EXT-X-KEY:METHOD=SAMPLE-AES-CTR,KEYFORMAT="urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed",KEYFORMATVERSIONS="1",URI="data:text/plain;base64,' + PSSH + '"\n#EXT-X-MAP') if mode == "drm" else text
        if mode == "gone":
            return None
        if mode == "page":
            return "text/html", b"<!DOCTYPE html><title>Gone</title>"
        if mode == "frozen" and "." in name and name != "init.mp4":
            return kind, f"{folder}/{int(name.split('.')[0]) % self.count}.{name.split('.')[1]}"
        if name == "init.mp4":
            return kind, f"{folder}/init.mp4"
        stored = self.segment(name) if "." in name else None
        return (kind, f"{folder}/{stored}") if stored else None


PAGE = """<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>{title}</title>
<style>body{{background:#0B0D0C;color:#F3F1EA;font:18px sans-serif;margin:24px}}a{{color:#5FD39A;display:block;padding:10px 0}}video{{width:100%;max-width:640px;background:#000;border-radius:12px}}</style>
<h2>{title}</h2>{body}"""


# As such pages are: menus, links that only say "Watch", a picture and a title for one page, links that come later, and some that lead nowhere.
HUB = """<nav><a href="/">Start</a><a href="/login">Login</a><a href="/popups">News</a></nav>
<h3>Football</h3>
<table><tr><td>19:00</td><td>North - South</td><td><a href="/watch/live">Watch</a></td></tr>
<tr><td>21:00</td><td>East - West</td><td><a href="/watch/aes">Link 1</a> <a href="/framed">Link 2</a></td></tr></table>
<h3>Films</h3>
<a href="/watch/vod"><img alt="" width="40" height="20"></a><a href="/watch/vod">The Long Clip</a>
<a href="/watch/file">The Short Clip</a><a href="/watch/hidden">No Ending</a><a href="/dead">Over since yesterday</a><a href="/watch/gone">Without a picture</a><a href="/watch/frozen">Stands still</a><a href="/watch/page">A page for a picture</a><a href="/watch/drm">Protected</a><a href="/match">Three pages away</a><a href="/popups">Forum</a>
<a href="/watch/dash" style="display:none">Not to be seen</a><a href="https://t.me/example">Telegram</a>
<div id="late"></div><script>setTimeout(function(){document.getElementById('late').innerHTML='<a href="/watch/dash">Comes later</a>'},1000)</script>
<footer><a href="/privacy">Privacy</a></footer>"""


# Further down: a page with a list of links, one of them to a page that is in the way.
WAY = {
    "/match": '<h2>Upper - Lower</h2><a href="/news">News</a><a href="/wall">Link 1</a><a href="/watch/bound">Link 2</a>',
    "/wall": '<script src="https://a.popads.net/x.js"></script><script>setTimeout(function(){location.href="https://www.popads.net/go"},300)</script><a href="https://www.popads.net/win">You have won</a><a href="/watch/live?from=wall">Continue</a>',
    "/news": '<a href="/news/1">First</a><a href="/news/2">Second</a>',
    "/news/1": "Nothing new", "/news/2": "Nothing new",
}


# Many sites with the same things to watch, each in words of its own, for the list of all saved pages.
MATCHES = [("Football", "Northtown", "Southport", "19:00", "live"), ("Football", "Eastfield", "Westbrook", "20:30", "live"), ("Football", "Upperham", "Lowerby", "21:00", "gone"),
           ("Women's Football", "Northtown", "Southport", "19:00", "live"), ("Ice Hockey", "Lake Bears", "River Wolves", "20:00", "aes"), ("Basketball", "Northtown", "Southport", "20:00", "live")]
FILMS = [("The Long Clip", "vod"), ("Clock with Colours", "file"), ("The Lost Clip", "gone")]
SITES = 40


def site_links(number):
    """(heading, words around the link, words of the link, mode, title) for what one site has: five of the matches, two films and a channel of its own."""
    links = []
    for i in range(5):
        topic, home, away, at, mode = MATCHES[(number + i) % len(MATCHES)]
        style = number % 3
        if style == 0:
            links.append((topic, f"{at} {home} - {away}", "Watch", mode, f"{home} - {away}"))
        elif style == 1:
            links.append(("LIVE " + topic.upper(), "", f"{home} vs {away} Live Stream HD", mode, f"Watch {home} vs {away} live"))
        else:
            hour = (int(at[:2]) + 18) % 24          # in another time zone
            links += [(topic, f"{hour}:{at[3:]} {away} @ {home}", f"Link {n}", m, f"{away} @ {home}") for n, m in ((1, "live" if number % 2 else "gone"), (2, mode))]
    links += [("Films", "", name, mode, name) for name, mode in (FILMS[number % 3], FILMS[(number + 1) % 3])]
    links.append(("Channels", "", f"Channel {number}", "choice-live", f"Channel {number}"))
    return links


def site_page(number):
    if number % 10 == 0:          # nothing to be found by itself
        return "Are you human?", '<form action="/human"><label><input type="checkbox"> I am human</label><button>Go on</button></form>'
    body, before = "", None
    for heading, around, words, mode, title in site_links(number):
        if heading != before:
            body += f"<h3>{html.escape(heading)}</h3>"
        before = heading
        link = f'<a href="/play/{number}/{mode}/{urllib.parse.quote(title, safe="")}?{urllib.parse.quote(heading + words)}">{html.escape(words)}</a>'
        body += f"<table><tr><td>{html.escape(around)}</td><td>{link}</td></tr></table>" if around else link
    return f"Test site {number}", '<nav><a href="/sites">All sites</a><a href="/login">Login</a></nav>' + body + '<footer><a href="/privacy">Privacy</a></footer>'


# Timetables: what begins when, in ways that a machine can read. Minutes after the server has begun, heading, over it, words, how the time is written.
TIMES = {
    1: [(0, "Premier League", "Football", "Northtown vs Southport | Premier League", "time"), (4, "Premier League", "Football", "Hillside vs Bayview", "time"), (45, "Group C", "World Cup", "Lakeland vs Riverland", "time"),
        (45, "Group D", "World Cup", "Moorland vs Iceland", "time"), (400, "Concerts", "", "Harbour Brass Band", "time")],
    2: [(0, "Football", "", "FC Northtown - Southport", "data"), (4, "Football", "", "Bayview-Hillside", "data"), (47, "Football", "", "Riverland at Lakeland", "data"), (90, "Rugby Union", "", "Lakeland - Riverland", "zone"),
        (2000, "Football", "", "Next week - Far away", "time"), (30, "Football", "", "Nobody - Knows When", "none")],
}


def times_page(number, begun):
    body, before = "", ()
    for minutes, heading, over, words, how in TIMES[number]:
        at = begun + minutes * 60
        utc = time.strftime("%Y-%m-%dT%H:%M:%S", time.gmtime(at))
        when = {"time": f'<time datetime="{utc}Z">{utc[11:16]}</time>', "data": f'<span data-start="{int(at)}" data-updated="{int(at) + 7200}">{utc[11:16]}</span>',
                "zone": f'<time datetime="{time.strftime("%Y-%m-%dT%H:%M", time.gmtime(at + 7200))}+0200">{utc[11:16]}</time>', "none": f'<time datetime="{utc}">{utc[11:16]}</time>'}[how]
        if before != (over, heading):
            body += (f"<h2>{over}</h2>" if over and over not in before else "") + f"<h{3 if over else 2}>{heading}</h{3 if over else 2}>"
        before = over, heading
        body += f'<table><tr><td>{when}</td><td>{html.escape(words)}</td><td><a href="/later/{int(at)}/live/{urllib.parse.quote(words, safe="")}">Watch</a></td></tr></table>'
    return f"Timetable {number}", f"<h1>Timetable {number}</h1>{body}"


PLAY = '<video id="v" controls muted autoplay playsinline></video><p id="s"></p><script src="/player.js"></script><script>play({mode!r}, {link!r})</script>'
BUTTON = '<div id="p" class="{name}" style="width:100%;max-width:640px;height:200px;background:#222;border-radius:12px;display:flex;align-items:center;justify-content:center;cursor:pointer">&#9654;</div>'


def way(name, link, mode):
    """The body of a page in WAYS."""
    if name == "tap":
        return BUTTON.format(name="play-overlay") + '<script>document.getElementById("p").onclick=function(){this.outerHTML=\'<iframe src="/watch/live" allow="autoplay" width="100%" height="300"></iframe>\'}</script>'
    if name == "tap-tag":
        return f'<video id="v" muted playsinline preload="none" style="display:none"></video>{BUTTON.format(name="big-play-button")}<script>document.getElementById("p").onclick=function(){{var v=document.getElementById("v");this.remove();v.style.display="";v.src={link!r};v.play()}}</script>'
    if name == "tap-twice":
        return BUTTON.format(name="player-poster") + '<script>document.getElementById("p").onclick=function(){this.outerHTML=\'<iframe src="/way/tap" allow="autoplay" width="100%" height="300"></iframe>\'}</script>'
    if name == "srcdoc":
        return f'<iframe allow="autoplay" width="100%" height="300" srcdoc="{html.escape(PLAY.format(mode=mode, link=link))}"></iframe>'
    if name == "worker":
        return f'<p id="s"></p><script>var w=new Worker("/worker.js");w.onmessage=function(e){{document.getElementById("s").textContent="Playlist loaded "+e.data}};w.postMessage({link!r})</script>'
    if name == "inline":
        lines = ["#EXTM3U", '#EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=640x360,CODECS="avc1.4d401e,mp4a.40.2"', link.rsplit("/", 1)[0] + "/360/list.m3u8"]
        return f'<video id="v" controls muted autoplay playsinline></video><p id="s"></p><script src="/player.js"></script><script>play("vod", URL.createObjectURL(new Blob([{json.dumps(chr(10).join(lines))}])))</script>'
    return f'<video id="v" controls muted autoplay playsinline src="/go?{urllib.parse.quote(link, safe="")}"></video>'


class Pages(http.server.BaseHTTPRequestHandler):
    site, stream_port, quiet = None, 8081, False

    def do_GET(self):
        path = self.path.split("?")[0]
        mode = path[len("/watch/"):] if path.startswith("/watch/") else None
        if path == "/":
            body = "".join(f'<a href="/watch/{m}">{html.escape(t)}</a>' for m, t in MODES.items()) + '<a href="/popups">Pop-ups</a><a href="/hub">Hub</a><a href="/ways">Ways to a player</a><a href="/sites">Many sites</a><a href="/times/1">Timetable 1</a><a href="/times/2">Timetable 2</a>'
            self.reply(200, "text/html", PAGE.format(title="Test streams", body=body))
        elif path == "/ways":
            body = "".join(f'<a href="/way/{n}">{html.escape(t)}</a>' for n, (t, _) in WAYS.items()) + '<a href="/watch/live?tab" target="_blank">Opens in a new tab</a>'
            self.reply(200, "text/html", PAGE.format(title="Ways to a player", body=body))
        elif path == "/sites":
            self.reply(200, "text/html", PAGE.format(title="Many sites", body="".join(f'<a href="/site/{n}">Test site {n}</a>' for n in range(1, SITES + 1))))
        elif path.startswith("/site/") and path[len("/site/"):].isdigit():
            title, body = site_page(int(path[len("/site/"):]))
            self.reply(200, "text/html", PAGE.format(title=title, body=body))
        elif path in ("/times/1", "/times/2"):
            title, body = times_page(int(path[-1]), self.site.begun)
            self.reply(200, "text/html", PAGE.format(title=title, body=body))
        elif path.startswith("/later/") and len(path.split("/")) == 5 and path.split("/")[2].isdigit() and path.split("/")[3] in MODES:
            _, _, at, mode, title = path.split("/")
            title = html.escape(urllib.parse.unquote(title))
            if self.site.clock() < int(at):
                self.reply(200, "text/html", PAGE.format(title=title, body="Not yet"))
            else:
                self.player(PLAY, mode, title)
        elif path == "/worker.js":
            self.reply(200, "text/javascript", "onmessage=function(e){fetch(e.data,{credentials:'include'}).then(r=>r.text()).then(t=>postMessage(t.length))}")
        elif path == "/go":
            self.reply(302, "text/plain", "", {"Location": urllib.parse.unquote(self.path.partition("?")[2])})
        elif path == "/hub":
            cookies = dict(p.strip().split("=", 1) for p in self.headers.get("Cookie", "").split(";") if "=" in p)
            cookie = self.site.visit(cookies.get("seat"), self.headers.get("User-Agent"), self.client_address[0])
            self.reply(200, "text/html", PAGE.format(title="Hub", body=HUB), {"Set-Cookie": f"seat={cookie}; Path=/; HttpOnly"})
        elif path in WAY:
            self.reply(200, "text/html", PAGE.format(title=path[1:].title(), body='<nav><a href="/hub">Hub</a><a href="/news">News</a></nav>' + WAY[path]))
        elif path in ("/dead", "/framed"):
            link = f"http://{self.headers.get('Host', 'localhost').rsplit(':', 1)[0]}:{self.stream_port}/s/0-0/live/master.m3u8"
            body = f'<video id="v"></video><p id="s"></p><script src="/player.js"></script><script>play("live", {link!r})</script>' if path == "/dead" else '<iframe src="/watch/live" allow="autoplay"></iframe>'
            self.reply(200, "text/html", PAGE.format(title=path[1:].title(), body=body))
        elif path == "/player.js":
            with open(os.path.join(HERE, "player.js"), encoding="utf8") as f:
                self.reply(200, "text/javascript", f.read())
        elif path == "/popups":
            self.reply(200, "text/html", PAGE.format(title="Pop-ups", body="""<a href="/" target="_blank">Link to a new tab</a><a href="https://www.popads.net/win" target="_blank">Advertising in a new tab</a><a href="https://0.07c225f3.online/win" target="_blank">Advertising from the long list</a>
                <a href="#" onclick="window.open('/?popup');return false">Window by a tap</a><script>setTimeout(function(){window.open('/?by-itself')},1000)</script>"""))
        elif path.startswith("/play/") and len(path.split("/")) == 5 and path.split("/")[3] in MODES:
            self.player(PLAY, path.split("/")[3], html.escape(urllib.parse.unquote(path.split("/")[4])))
        elif mode in MODES or path[len("/way/"):] in WAYS and path.startswith("/way/"):
            name = path[len("/way/"):]
            title, mode = (MODES[mode], mode) if mode else WAYS[name]
            self.player(PLAY if path.startswith("/watch/") else name, mode, title)
        else:
            self.reply(404, "text/plain", "")

    def player(self, how, mode, title):
        cookies = dict(p.strip().split("=", 1) for p in self.headers.get("Cookie", "").split(";") if "=" in p)
        cookie = self.site.visit(cookies.get("seat"), self.headers.get("User-Agent"), self.client_address[0])
        host = self.headers.get("Host", "localhost").rsplit(":", 1)[0]
        link = f"http://{host}:{self.stream_port}{self.site.link(cookie, mode)}"
        body = PLAY.format(mode=mode, link=link) if how == PLAY else way(how, link, mode)
        self.reply(200, "text/html", PAGE.format(title=title, body=body), {"Set-Cookie": f"seat={cookie}; Path=/; HttpOnly"})

    def reply(self, status, kind, body, headers={}):
        body = body.encode() if isinstance(body, str) else body
        self.send_response(status)
        for name, value in {"Content-Type": kind, "Content-Length": len(body), "Cache-Control": "no-store", **headers}.items():
            self.send_header(name, str(value))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass

    def say(self, text):
        if not self.quiet:
            print(time.strftime("%H:%M:%S"), self.client_address[0], text, flush=True)


class Streams(Pages):
    def do_GET(self):
        parts = urllib.parse.unquote(self.path.split("?")[0]).split("/", 4)
        if len(parts) != 5 or parts[1] != "s":
            return self.reply(404, "text/plain", "")
        token, mode, path = parts[2:]
        cors = {"Access-Control-Allow-Origin": self.headers.get("Origin", "*"), "Access-Control-Allow-Credentials": "true"}
        refused = self.site.refusal(token, mode, self.headers, self.client_address[0])
        if refused:
            self.say(f"{refused[0]} {mode}/{path}: {refused[1]}")
            return self.reply(refused[0], "text/plain", refused[1], cors)
        answer = self.site.answer(mode, path)
        if not answer:
            self.say(f"404 {mode}/{path}")
            return self.reply(404, "text/plain", "", cors)
        kind, what = answer
        if isinstance(what, str) and not what.startswith("#EXTM3U"):
            try:
                with open(os.path.join(self.site.media, what), "rb") as f:
                    what = f.read()
            except FileNotFoundError:
                self.say(f"404 {mode}/{path}")
                return self.reply(404, "text/plain", "", cors)
        self.say(f"200 {mode}/{path}")
        size = len(what)
        wanted = self.headers.get("Range", "")
        if wanted.startswith("bytes=") and "," not in wanted and isinstance(what, bytes):
            first, _, last = wanted[6:].partition("-")
            begin = int(first) if first else max(0, size - int(last))
            end = min(int(last), size - 1) if first and last else size - 1
            if begin >= size:
                return self.reply(416, "text/plain", "", {**cors, "Content-Range": f"bytes */{size}"})
            return self.reply(206, kind, what[begin:end + 1], {**cors, "Accept-Ranges": "bytes", "Content-Range": f"bytes {begin}-{end}/{size}"})
        self.reply(200, kind, what, {**cors, "Accept-Ranges": "bytes"})


class Server(http.server.ThreadingHTTPServer):
    daemon_threads = True

    def handle_error(self, request, client_address):
        pass          # a player that hangs up in the middle of a segment is nothing unusual


def serve(site, host="0.0.0.0", page_port=8080, stream_port=8081, quiet=False):
    """Starts both servers in threads and returns them."""
    streams = Server((host, stream_port), type("S", (Streams,), {"site": site, "quiet": quiet}))
    pages = Server((host, page_port), type("P", (Pages,), {"site": site, "stream_port": streams.server_port, "quiet": quiet}))
    site.page_port = pages.server_port
    for server in (streams, pages):
        threading.Thread(target=server.serve_forever, daemon=True).start()
    return pages, streams


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--host", default="0.0.0.0")
    p.add_argument("--port", type=int, default=8080, help="pages; streams are on the next one")
    p.add_argument("--expires", type=float, default=120, help="seconds")
    p.add_argument("--refuse-with", type=int, default=403, choices=(401, 403, 404, 410))
    p.add_argument("--window", type=int, default=6)
    a = p.parse_args()
    media = os.path.join(HERE, "media")
    make_media(media)
    pages, streams = serve(Site(media, a.expires, a.refuse_with, a.window), a.host, a.port, a.port + 1 if a.port else 0)
    print(f"Pages on port {pages.server_port}, streams on {streams.server_port}, links last {a.expires:g} s", flush=True)
    try:
        threading.Event().wait()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
