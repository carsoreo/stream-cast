// Asked of a page: its links, in the order of the page, each with the words that say what it is.
(function () {
  var empty = {};
  'watch play open view click here live now online free stream streams link source server channel hd fhd uhd sd 4k more details go'.split(' ').forEach(function (w) { empty[w] = true; });
  var inMenu = 'nav,header,footer,[role=navigation],[role=banner],[role=contentinfo]';
  var answer = [], seen = 0;

  // Word by word: one pattern for the whole text would take for ever on some.
  function saysNothing(text) {
    return text.slice(0, 300).toLowerCase().split(/[\s!-\/:-@\[-`{-~\u00a0-\u00bf\u2000-\u2bff\ud800-\udfff]+/).every(function (w) { return !w || empty.hasOwnProperty(w) || /^\d+p?$/.test(w); });
  }

  function words(e) { return (e.innerText || '').trim(); }

  // "Watch" or "Link 2" says nothing: the row it stands in does. The links of that row are left out, but for its own when there are several.
  function around(a) {
    for (var e = a.parentElement, up = 0; e && e !== e.ownerDocument.body && up < 5; e = e.parentElement, up++) {
      var text = words(e);
      if (text.length > 300) return '';
      var others = Array.prototype.map.call(e.querySelectorAll('a,button'), words);
      var left = text.split(/[\n\t]+/).map(function (t) { return t.trim(); })
        .filter(function (t) { return t && others.indexOf(t) < 0; }).join(' ');
      if (!saysNothing(left)) return left + (e.querySelectorAll('a[href]').length > 1 && words(a) ? ' · ' + words(a) : '');
    }
    return '';
  }

  function look(doc) {
    var heading = '';
    doc.querySelectorAll('h1,h2,h3,h4,h5,h6,a[href],iframe').forEach(function (e) {
      if (seen > 2000) return;
      if (e.tagName === 'IFRAME') {
        try { if (e.contentDocument) look(e.contentDocument); } catch (no) { /* another site's */ }
        return;
      }
      if (e.tagName !== 'A') { heading = words(e); return; }
      if (!/^https?:/i.test(e.href) || !e.getClientRects().length) return;          // not to be seen
      seen++;
      var own = words(e), picture = e.querySelector('img[alt]');
      var name = own;
      if (saysNothing(own)) {
        var label = e.getAttribute('aria-label') || e.title || (picture ? picture.alt : '');
        name = !saysNothing(label) ? label : around(e);
        if (!name) name = heading && !e.closest('h1,h2,h3,h4,h5,h6') ? heading + (own ? ' · ' + own : '') : own;
      }
      answer.push({url: e.href, name: name.slice(0, 300), menu: !!e.closest(inMenu)});
    });
  }

  try { look(document); } catch (e) { /* what there is */ }
  return {page: location.href, player: !!document.querySelector('video,iframe,frame,embed,object') || !!(window.streamcastButton && window.streamcastButton()), links: answer};
})()
