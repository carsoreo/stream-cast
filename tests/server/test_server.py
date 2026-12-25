import os, re, sys, tempfile, unittest, urllib.error, urllib.request
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import server

AGENT = "Test/1.0"


class Clock:
    now = 1_700_000_000.0

    def __call__(self):
        return self.now


class Rules(unittest.TestCase):
    def setUp(self):
        self.clock = Clock()
        self.site = server.Site("", expires=60, clock=self.clock)
        self.cookie = self.site.visit(None, AGENT, "10.0.0.2")
        self.sent = {"Host": "10.0.0.9:8081", "User-Agent": AGENT, "Cookie": f"a=b; seat={self.cookie}", "Referer": "http://10.0.0.9:8080/", "Origin": "http://10.0.0.9:8080"}

    def ask(self, mode="live", address="10.0.0.2", link=None, **changed):
        token = (link or self.site.link(self.cookie, mode)).split("/")[2]
        headers = {k: v for k, v in {**self.sent, **{k.replace("_", "-"): v for k, v in changed.items()}}.items() if v is not None}
        refusal = self.site.refusal(token, mode, headers, address)
        return refusal and refusal[1]

    def test_everything_the_page_sends_is_needed(self):
        self.assertIsNone(self.ask())
        self.assertEqual(self.ask(Cookie=None), "cookie")
        self.assertEqual(self.ask(User_Agent="Other"), "user-agent")
        self.assertEqual(self.ask(Referer=None), "referer")
        self.assertEqual(self.ask(Referer="http://10.0.0.9:80801/"), "referer")
        self.assertEqual(self.ask(Origin=None), "origin")
        self.assertIsNone(self.ask(mode="file", Origin=None))

    def test_a_video_tag_sends_no_origin(self):
        self.assertIsNone(self.ask(mode="tag", Origin=None))
        self.assertEqual(self.ask(mode="disguised", Origin=None), "origin")
        self.assertEqual(self.site.answer("disguised", "style.css")[0], "text/css")

    def test_a_link_runs_out(self):
        link = self.site.link(self.cookie, "live")
        self.clock.now += 59
        self.assertIsNone(self.ask(link=link))
        self.clock.now += 2
        self.assertEqual(self.ask(link=link), "ran out")
        self.assertIsNone(self.ask())

    def test_a_link_cannot_be_changed(self):
        link = self.site.link(self.cookie, "live")
        self.assertEqual(self.ask(mode="vod", link=link), "signature")
        self.assertEqual(self.ask(link=link.replace("/s/1", "/s/2")), "signature")

    def test_bound_to_the_device(self):
        self.assertIsNone(self.ask(mode="bound"))
        self.assertEqual(self.ask(mode="bound", address="10.0.0.3"), "address")

    def test_the_live_window_slides(self):
        def numbers():
            return [int(n) for n in re.findall(r"^(\d+)\.m4s", self.site.live("360", "m4s"), re.M)]
        before = numbers()
        self.clock.now += 4
        self.assertEqual(numbers(), [n + 2 for n in before])
        self.assertEqual(self.site.segment(f"{before[0]}.m4s"), f"{before[0] % 30}.m4s")
        self.clock.now += 60
        self.assertIsNone(self.site.segment(f"{before[-1]}.m4s"))
        self.assertIsNone(self.site.segment("99999999999.m4s"))

    def test_discontinuities_are_counted(self):
        def count():
            text = self.site.live("360", "m4s")
            return int(re.search(r"DISCONTINUITY-SEQUENCE:(\d+)", text)[1]), text.count("#EXT-X-DISCONTINUITY\n")
        seen = []
        for _ in range(40):
            seen.append(count())
            self.clock.now += 2
        self.assertEqual({with_ for _, with_ in seen}, {0, 1})
        for (a, in_a), (b, in_b) in zip(seen, seen[1:]):
            self.assertIn(b - a, (0, in_a))          # one that slides out of the window is counted from then on
            self.assertIn(b + in_b - a - in_a, (0, 1))

    def test_a_playlist_with_choices(self):
        video, live = (self.site.answer(mode, "master.m3u8")[1] for mode in ("choice", "choice-live"))
        self.assertEqual((video.count("TYPE=AUDIO"), video.count("TYPE=SUBTITLES"), video.count("STREAM-INF")), (2, 3, 3))
        self.assertEqual((live.count("TYPE=AUDIO"), live.count("TYPE=SUBTITLES"), live.count("STREAM-INF")), (2, 0, 2))
        for path in re.findall(r'URI="([^"]+)"', video):
            self.assertIsNotNone(self.site.answer("choice", path), path)

    def test_many_sites_with_the_same_things(self):
        for number in range(1, server.SITES + 1):
            title, body = server.site_page(number)
            links = re.findall(r'href="/play/\d+/([\w-]+)/', body)
            self.assertEqual(len(links), 0 if number % 10 == 0 else 13 if number % 3 == 2 else 8, title)
            self.assertLessEqual(set(links), set(server.MODES))

    def test_timetables(self):
        for number in server.TIMES:
            title, body = server.times_page(number, self.clock.now)
            self.assertEqual(body.count("<a href="), len(server.TIMES[number]), title)
        self.assertIn(f'data-start="{int(self.clock.now) + 240}"', body)
        self.assertIn('datetime="2023-11-14T22:13:20Z"', server.times_page(1, self.clock.now)[1])

    def test_no_way_out_of_the_folder(self):
        for path in ("360/../aes.bin", "../server.py", "360/..\\aes.bin", "aes.bin", "360/"):
            self.assertIsNone(self.site.answer("live", path), path)


class OverHttp(unittest.TestCase):
    def setUp(self):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        os.mkdir(os.path.join(d.name, "360"))
        for name in ("clip.mp4", "360/init.mp4"):
            with open(os.path.join(d.name, name), "wb") as f:
                f.write(b"0123456789")
        self.pages, self.streams = server.serve(server.Site(d.name), "127.0.0.1", 0, 0, quiet=True)
        for s in (self.pages, self.streams):
            self.addCleanup(s.server_close)
            self.addCleanup(s.shutdown)
        self.page = f"http://127.0.0.1:{self.pages.server_port}"

    def get(self, url, **headers):
        request = urllib.request.Request(url, headers={"User-Agent": AGENT, **headers})
        try:
            with urllib.request.urlopen(request) as r:
                return r.status, r.headers, r.read()
        except urllib.error.HTTPError as e:
            with e:
                return e.code, e.headers, e.read()

    def open(self, mode):
        _, headers, body = self.get(f"{self.page}/watch/{mode}")
        sent = {"Cookie": headers["Set-Cookie"].split(";")[0], "Referer": self.page + "/", "Origin": self.page}
        return re.search(rb"'(http://[^']+)'", body)[1].decode(), sent

    def test_a_stream_that_begins_later(self):
        now = int(server.time.time())
        self.assertIn(b"Not yet", self.get(f"{self.page}/later/{now + 60}/live/North%20-%20South")[2])
        self.assertIn(b"master.m3u8", self.get(f"{self.page}/later/{now - 1}/live/North%20-%20South")[2])

    def test_page_then_stream(self):
        link, sent = self.open("live")
        status, headers, body = self.get(link, **sent)
        self.assertEqual((status, headers["Content-Type"]), (200, "application/vnd.apple.mpegurl"))
        self.assertIn(b"360/list.m3u8", body)
        self.assertEqual(self.get(link)[::2], (403, b"cookie"))
        self.assertEqual(self.get(link.replace("master.m3u8", "360/init.mp4"), **sent)[2], b"0123456789")

    def test_a_part_of_a_file(self):
        link, sent = self.open("file")
        status, headers, body = self.get(link, Range="bytes=3-5", **sent)
        self.assertEqual((status, headers["Content-Range"], body), (206, "bytes 3-5/10", b"345"))
        self.assertEqual(self.get(link, Range="bytes=-2", **sent)[2], b"89")
        self.assertEqual(self.get(link, Range="bytes=10-", **sent)[0], 416)

    def test_the_key_is_behind_the_same_check(self):
        link, sent = self.open("aes")
        key = link.replace("master.m3u8", "aes/enc.key")
        self.assertEqual(self.get(key, **sent)[2], server.KEY)
        self.assertEqual(self.get(key)[0], 403)

    def test_an_address_without_an_extension(self):
        link, sent = self.open("hidden")
        self.assertNotIn(".m3u8", link)
        self.assertIn("mpegurl", self.get(link, **sent)[1]["Content-Type"])


if __name__ == "__main__":
    unittest.main()
