// Runs in every frame before the page's own scripts. Tells the app what kind of answer a request got: many playlists have an
// address that does not show it. The page's requests and answers stay as they are.
(function () {
  if (!window.streamcast || window.streamcast.watching) return;
  window.streamcast.watching = true;
  var media = /mpegurl|dash\+xml|^(video|audio)\//i;
  var maybe = /^(text\/plain|application\/octet-stream|binary\/octet-stream|application\/text)?(;|$)/i;

  function tell(asked, type, head) {
    try {
      window.streamcast.postMessage(JSON.stringify({asked: new URL(asked, document.baseURI).href, type: type || '', head: head || ''}));
    } catch (e) { /* no address */ }
  }

  function inside(text) {
    if (typeof text !== 'string' || text.slice(0, 10).indexOf('#EXTM3U') < 0) return '';
    return text.indexOf('#EXT-X-STREAM-INF') >= 0 ? 'master' : 'media';
  }

  function small(length) { return length !== null && +length < 2000000; }

  var fetched = window.fetch;
  if (fetched) {
    window.fetch = function (what) {
      var asked = what && what.url ? what.url : String(what);
      var answer = fetched.apply(this, arguments);
      answer.then(function (r) {
        var type = r.headers.get('content-type') || '';
        if (/mpegurl/i.test(type) || /\.m3u8?($|\?)/i.test(asked) || (maybe.test(type) && small(r.headers.get('content-length')))) {
          r.clone().text().then(function (text) {
            var head = inside(text);
            if (head || media.test(type)) tell(asked, type, head);
          }, function () {});
        } else if (media.test(type)) {
          tell(asked, type);
        }
      }, function () {});
      return answer;
    };
  }

  var open = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function (method, url) {
    var asked = String(url);
    this.addEventListener('load', function () {
      try {
        var type = this.getResponseHeader('content-type') || '';
        var head = this.responseType === '' || this.responseType === 'text' ? inside(this.responseText)
          : this.responseType === 'arraybuffer' && this.response && this.response.byteLength < 2000000 ? inside(new TextDecoder().decode(this.response)) : '';
        if (head || media.test(type)) tell(asked, type, head);
      } catch (e) { /* not ours to break */ }
    });
    return open.apply(this, arguments);
  };

  // Once it is on the TV, the phone's own picture and sound stop. The app can only reach frames that have written to it.
  window.streamcast.onmessage = function (e) {
    if (e.data === 'pause') document.querySelectorAll('video,audio').forEach(function (v) { v.pause(); });
  };
  document.addEventListener('play', function () { window.streamcast.postMessage('{}'); }, true);

  // A video tag with a plain link.
  document.addEventListener('loadedmetadata', function (e) {
    var src = e.target && e.target.currentSrc;
    if (src && /^https?:/i.test(src)) tell(src, 'video/unknown');
  }, true);
})();
