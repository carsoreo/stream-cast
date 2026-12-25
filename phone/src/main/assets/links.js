// Asked of a page: its links, in the order of the page, each with the words that say what it is, the headings it
// stands under, and when it begins.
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

  // Only times that mean one moment everywhere: with their date and time zone, or as a number. "19:00" may be another country's.
  function moment(text) {
    var t = String(text).trim();
    if (/^1\d{9}$/.test(t)) return t * 1000;
    if (/^1\d{12}$/.test(t)) return +t;
    if (!/^\d{4}-\d\d-\d\d[T ]\d\d:\d\d(:\d\d(\.\d+)?)?\s*(Z|[+-]\d\d:?\d\d)$/i.test(t)) return 0;
    return Date.parse(t.replace(' ', 'T').replace(/\s/g, '').replace(/([+-]\d\d)(\d\d)$/, '$1:$2')) || 0;
  }

  function saysWhen(attribute, e) {
    var name = attribute.name.toLowerCase();
    if (name === 'datetime') return e.tagName === 'TIME';
    if (name === 'content') return /startdate/i.test(e.getAttribute('itemprop') || '');
    return /^data-.*(start|kick|begin|time|date|unix|utc|stamp)/.test(name) && !/end|finish|until|expir|updat|publish|creat|modif|post|upload|server|now/.test(name);
  }

  // For what stands close around a time: all the moments that are named within.
  function times(doc) {
    var within = new Map();
    doc.querySelectorAll('*').forEach(function (e) {
      for (var i = 0; i < e.attributes.length; i++) {
        var at = saysWhen(e.attributes[i], e) ? moment(e.attributes[i].value) : 0;
        for (var on = e, up = 0; at && on && on !== doc.body && up < 6; on = on.parentElement, up++) {
          if (!within.has(on)) within.set(on, new Set());
          within.get(on).add(at);
        }
      }
    });
    return within;
  }

  // The row a link stands in has to name one moment, and nothing else that may be meant.
  function starts(a, within) {
    for (var e = a, up = 0; e && e !== e.ownerDocument.body && up < 6; e = e.parentElement, up++) {
      if (!within.has(e)) continue;
      var at = within.get(e), text = words(e);
      var others = Array.prototype.some.call(e.querySelectorAll('a[href]'), function (b) { return b !== a && b.href !== a.href && !saysNothing(words(b)); });
      if (at.size !== 1 || text.length > 300 || others) return 0;
      at = at.values().next().value;
      // Midnight often stands for a day without a time.
      return at % 86400000 === 0 && !/\d[:.]\d\d|\d\s*[ap]\.?m/i.test(text) ? 0 : at;
    }
    return 0;
  }

  function look(doc) {
    var moments = times(doc), heading = '', above = [], within = null, inHeading = 'h1,h2,h3,h4,h5,h6';

    // Those that are not about this link alone, the nearest first. The first of all is the name of the page.
    function over(a, name) {
      var own = a.closest(inHeading), level = own ? +own.tagName[1] : 8, all = [];
      if (level > 7 && !(within && within.contains(a))) level--;          // that of another table
      while (--level > 1) if (above[level] && name !== above[level] && above[level] !== document.title.trim()) all.push(above[level].slice(0, 100));
      return all;
    }

    doc.querySelectorAll(inHeading + ',caption,summary,a[href],iframe').forEach(function (e) {
      if (seen > 2000) return;
      if (e.tagName === 'IFRAME') {
        try { if (e.contentDocument) look(e.contentDocument); } catch (no) { /* another site's */ }
        return;
      }
      if (e.tagName !== 'A') {
        var level = +e.tagName[1] || 7;
        above.length = level;
        above[level] = words(e);
        if (level < 7) heading = above[level];
        else within = e.parentElement;
        return;
      }
      if (!/^https?:/i.test(e.href) || !e.getClientRects().length) return;          // not to be seen
      seen++;
      var own = words(e), picture = e.querySelector('img[alt]');
      var name = own;
      if (saysNothing(own)) {
        var label = e.getAttribute('aria-label') || e.title || (picture ? picture.alt : '');
        name = !saysNothing(label) ? label : around(e);
        if (!name) name = heading && !e.closest('h1,h2,h3,h4,h5,h6') ? heading + (own ? ' · ' + own : '') : own;
      }
      answer.push({url: e.href, name: name.slice(0, 300), headings: over(e, name), starts: starts(e, moments), menu: !!e.closest(inMenu)});
    });
  }

  try { look(document); } catch (e) { /* what there is */ }
  return {page: location.href, title: document.title, player: !!document.querySelector('video,iframe,frame,embed,object') || !!(window.streamcastButton && window.streamcastButton()), links: answer};
})()
