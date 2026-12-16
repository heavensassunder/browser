/* Offline, best-effort visual-line extraction. No PDF JavaScript is executed. */
(function (root) {
  'use strict';
  function linesFromItems(items) {
    if (items.length > 50000) throw new Error('This page contains too many text fragments.');
    var parts = [];
    items.forEach(function (item) {
      if (typeof item.str !== 'string' || !item.transform || item.transform.length < 6) return;
      var text = item.str.replace(/[\u0000-\u001f\u007f-\u009f]/g, ' ').replace(/\s+/g, ' ').trim();
      var x = item.transform[4], y = item.transform[5];
      if (!text || !isFinite(x) || !isFinite(y)) return;
      var height = Math.abs(item.height || item.transform[3] || 10);
      parts.push({x:x, y:y, height:height, width: Math.max(0, item.width || 0), text:text});
    });
    parts.sort(function(a,b) { return b.y - a.y || a.x - b.x; });
    var rows = [];
    parts.forEach(function(p) {
      var row = rows.length && rows[rows.length - 1];
      if (!row || Math.abs(row.y - p.y) > Math.min(4, Math.max(2, p.height * 0.35))) {
        row = {y:p.y, parts:[]}; rows.push(row);
      }
      row.parts.push(p);
    });
    var output = [];
    rows.forEach(function(row) {
      row.parts.sort(function(a,b) { return a.x - b.x; });
      var line = row.parts.map(function(p){ return p.text; }).join(' ').replace(/\s+/g, ' ').trim();
      // Android's per-cell limit is 2,000 UTF-16 units. Avoid splitting a surrogate pair.
      while (line.length > 1800) {
        var cut = 1800;
        if (line.charCodeAt(cut - 1) >= 0xd800 && line.charCodeAt(cut - 1) <= 0xdbff) cut--;
        output.push(line.slice(0, cut)); line = line.slice(cut);
      }
      if (line) output.push(line);
    });
    return output;
  }
  if (typeof module !== 'undefined' && module.exports) module.exports = {linesFromItems:linesFromItems};
  if (!root || !root.PdfBridge) return;
  var chunks = [];
  root.pdfAppend = function(part) { chunks.push(part); };
  root.pdfStart = async function(firstPage, lastPage) {
    try {
      var encoded = chunks.join(''); chunks = [];
      var decoded = atob(encoded); encoded = null;
      var bytes = new Uint8Array(decoded.length);
      for (var i = 0; i < decoded.length; i++) bytes[i] = decoded.charCodeAt(i);
      decoded = null;
      var task = root.pdfjsLib.getDocument({data:bytes, isEvalSupported:false, useSystemFonts:false,
        disableFontFace:true, stopAtErrors:true, maxImageSize:0});
      var pdf = await task.promise;
      if (pdf.numPages > 100) throw new Error('This PDF has more than 100 pages. Split it into smaller PDFs.');
      firstPage = firstPage || 1; lastPage = lastPage || pdf.numPages;
      if (firstPage < 1 || lastPage < firstPage || lastPage > pdf.numPages)
        throw new Error('The selected page range is invalid. This PDF has ' + pdf.numPages + ' pages.');
      root.PdfBridge.begin(lastPage - firstPage + 1);
      var totalLines = 0, totalChars = 0;
      for (var pageNo = firstPage; pageNo <= lastPage; pageNo++) {
        var page = await pdf.getPage(pageNo);
        var content = await page.getTextContent({disableNormalization:false});
        var lines = linesFromItems(content.items);
        totalLines += lines.length;
        for (var j=0; j<lines.length; j++) totalChars += lines[j].length;
        if (totalLines > 8000 || totalChars > 1500000) throw new Error('This PDF has too much extracted text. Split it into smaller PDFs.');
        // Avoid Binder/Java bridge limits by sending one line at a time.
        for (var k=0; k<lines.length; k++) root.PdfBridge.line(pageNo, lines[k]);
        root.PdfBridge.pageDone(pageNo, lines.length);
        page.cleanup();
      }
      await pdf.destroy();
      root.PdfBridge.complete();
    } catch (e) {
      var msg = e && e.name === 'PasswordException' ? 'Password-protected PDFs are not supported.' : (e && e.message || 'The PDF could not be read.');
      root.PdfBridge.error(String(msg).slice(0,300));
    }
  };
  root.PdfBridge.ready();
}(typeof window === 'undefined' ? null : window));
