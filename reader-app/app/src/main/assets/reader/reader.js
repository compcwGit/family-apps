/* 장(XHTML) 하나를 화면 크기의 쪽으로 나눠 보여 준다. 앱과는 R(자바스크립트 인터페이스)로 주고받는다.
   위치는 '장 안에서 몇 번째 글자'로 기억해서 글자 크기·화면 방향이 바뀌어도 같은 문장으로 돌아간다. */
(function () {
  'use strict'
  var S, view, flow, layer, step = 1, pages = 1, page = 0, anchor = 0
  var nodes = [], starts = [], total = 0, leaving = 0, byUser = false
  var notes = [], hit = null, say = null // 형광펜, 찾은 말, 지금 읽는 문장
  var root = document.documentElement

  function wrap() {
    view = document.createElement('div'); view.id = 'r-view'
    flow = document.createElement('div'); flow.id = 'r-flow'
    while (document.body.firstChild) flow.appendChild(document.body.firstChild)
    view.appendChild(flow); document.body.appendChild(view)
    var warm = document.createElement('div'); warm.id = 'r-warm'; document.body.appendChild(warm)
    layer = document.createElement('div'); layer.id = 'r-marks'; view.appendChild(layer)
    var c = collect(flow)
    nodes = c.nodes; starts = c.starts; total = c.total
  }
  /** 글자 위치의 기준. 빈칸뿐인 조각은 세지 않는다. 검색도 같은 방법으로 세어야 자리가 맞는다. */
  function collect(el) {
    var c = { nodes: [], starts: [], total: 0 }
    var w = el.ownerDocument.createTreeWalker(el, NodeFilter.SHOW_TEXT), t
    while ((t = w.nextNode())) {
      if (!/\S/.test(t.data)) continue
      c.nodes.push(t); c.starts.push(c.total); c.total += t.length
    }
    return c
  }
  function joined(c) { return c.nodes.map(function (n) { return n.data }).join('') }

  /** 책과 형광펜 층을 함께 옮긴다. */
  function slide(x) {
    layer.style.transform = flow.style.transform = 'translate3d(' + x + 'px,0,0)'
  }
  function smooth(on) { flow.classList.toggle('anim', on); layer.classList.toggle('anim', on) }

  // ---- 형광펜 층: 글 위에 네모를 얹는다. 책 글 자체는 건드리지 않아서 글자 위치가 변하지 않는다. ----
  function rects(s, e) {
    var out = [], o = flow.getBoundingClientRect(), r = document.createRange()
    for (var k = 0; k < nodes.length; k++) {
      var a = starts[k], b = a + nodes[k].length
      if (b <= s) continue
      if (a >= e) break
      r.setStart(nodes[k], Math.max(0, s - a)); r.setEnd(nodes[k], Math.min(nodes[k].length, e - a))
      var l = r.getClientRects()
      for (var i = 0; i < l.length; i++) {
        if (l[i].width > 0.5) out.push({ x: l[i].left - o.left, y: l[i].top - o.top, w: l[i].width, h: l[i].height })
      }
    }
    return out
  }
  function draw(s, e, cls) {
    var l = rects(s, e)
    l.forEach(function (q) {
      var d = document.createElement('div')
      d.className = cls
      d.style.cssText = 'left:' + q.x + 'px;top:' + q.y + 'px;width:' + q.w + 'px;height:' + q.h + 'px'
      layer.appendChild(d)
    })
    return l
  }
  function paint() {
    layer.textContent = ''
    notes.forEach(function (n) { n.box = draw(n.s, n.e, 'c' + n.color + (n.memo ? ' memo' : '')) })
    if (hit) draw(hit[0], hit[1], 'hit')
    if (say) draw(say[0], say[1], 'say')
  }
  /** 책이 고쳐져 글자 위치가 밀렸으면 같은 글을 가까운 곳에서 다시 찾는다. */
  function setNotes(l) {
    var all = null
    notes = l.map(function (n) {
      all = all || joined({ nodes: nodes })
      if (n.text && all.slice(n.s, n.e) !== n.text) {
        var best = -1
        for (var i = all.indexOf(n.text); i >= 0; i = all.indexOf(n.text, i + 1)) {
          if (best < 0 || Math.abs(i - n.s) < Math.abs(best - n.s)) best = i
        }
        if (best < 0) return null
        n.s = best; n.e = best + n.text.length
      }
      return n
    }).filter(Boolean)
    paint()
  }
  function noteAt(x, y) {
    var o = flow.getBoundingClientRect()
    x -= o.left; y -= o.top
    for (var i = notes.length - 1; i >= 0; i--) {
      if (notes[i].box.some(function (q) { return x >= q.x - 4 && x <= q.x + q.w + 4 && y >= q.y - 6 && y <= q.y + q.h + 6 })) return notes[i]
    }
    return null
  }
  /** 손으로 고른 글의 [시작, 끝) 위치 */
  function picked() {
    var g = getSelection()
    if (!g || g.isCollapsed || !g.rangeCount) return null
    var r = g.getRangeAt(0), s = -1, e = -1
    for (var k = 0; k < nodes.length; k++) {
      if (!r.intersectsNode(nodes[k])) { if (s >= 0) break; continue }
      var a = nodes[k] === r.startContainer ? r.startOffset : 0
      var b = nodes[k] === r.endContainer ? r.endOffset : nodes[k].length
      if (b <= a) continue
      if (s < 0) s = starts[k] + a
      e = starts[k] + b
    }
    if (s < 0) return null
    var t = joined({ nodes: nodes }).slice(s, e)
    return /\S/.test(t) ? { s: s, e: e, text: t } : null
  }

  // ---- 본문 검색: 다른 장도 같은 방법으로 읽어 와서 글자 위치까지 찾는다 ----
  var finding = 0
  async function find(q, paths) {
    var me = ++finding, count = 0
    var words = q.trim().split(/\s+/).map(function (w) { return w.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') })
    var re = new RegExp(words.join('\\s*'), 'gi')
    for (var i = 0; i < paths.length && count < 300; i++) {
      var out = []
      try {
        var res = await fetch('/' + paths[i].split('/').map(encodeURIComponent).join('/'))
        var type = (res.headers.get('Content-Type') || '').indexOf('text/html') === 0 ? 'text/html' : 'application/xhtml+xml'
        var d = new DOMParser().parseFromString(await res.text(), type)
        var t = joined(collect(d.body)), m
        re.lastIndex = 0
        while ((m = re.exec(t)) && count < 300) {
          count++
          out.push({ s: m.index, e: m.index + m[0].length, f: m.index / t.length,
            a: t.slice(Math.max(0, m.index - 24), m.index), h: m[0], z: t.slice(m.index + m[0].length, m.index + m[0].length + 44) })
        }
      } catch (e) { /* 못 읽는 장은 건너뛴다 */ }
      if (me !== finding) return
      if (out.length) R.found(i, JSON.stringify(out))
    }
    R.foundAll()
  }

  // ---- 읽어주기: 문장으로 나누기. t 의 글자 자리는 책의 글자 자리와 1:1 로 맞는다 ----
  function sentences(from) {
    var out = [], BLOCK = 'p,li,h1,h2,h3,h4,h5,h6,td,th,blockquote,pre,div,dt,dd,figcaption,caption'
    function cut(base, t) {
      var a = 0
      for (var i = 0; i < t.length; i++) {
        var end = i === t.length - 1
        if (!end && /[.!?。…]/.test(t[i])) {
          var j = i + 1
          while (j < t.length && /[.!?…"'”’)\]]/.test(t[j])) j++
          if ((j === t.length || /\s/.test(t[j])) && j - a > 5) { i = j - 1; end = true }
        }
        if (!end && i - a > 250 && /\s/.test(t[i])) end = true
        if (end) {
          var x = t.slice(a, i + 1)
          if (/[\p{L}\p{N}]/u.test(x) && base + i + 1 > from) out.push({ s: base + a, e: base + i + 1, t: x.replace(/\s/g, ' ') })
          a = i + 1
        }
      }
    }
    for (var k = 0; k < nodes.length;) {
      var b = nodes[k].parentElement.closest(BLOCK), t = '', base = starts[k]
      do { t += nodes[k].data; k++ } while (k < nodes.length && nodes[k].parentElement.closest(BLOCK) === b)
      cut(base, t)
    }
    return out
  }
  function follow(off) {
    var p = pageOf(off)
    if (p !== page) { show(p, false); anchor = off; report() }
  }

  /** 책이 직접 칠한 밝은 상자와 흐린 회색 글자에 표시를 달아 둔다(테마 색을 입히려고). */
  function tag() {
    function rgb(c) { var m = c.match(/[\d.]+/g).map(Number); return { r: m[0], g: m[1], b: m[2], a: m.length > 3 ? m[3] : 1 } }
    function lum(c) { return (0.299 * c.r + 0.587 * c.g + 0.114 * c.b) / 255 }
    var all = flow.querySelectorAll('*'), marks = []
    for (var i = 0; i < all.length; i++) {
      var e = all[i]
      if (e.closest('svg') || e.nodeName === 'IMG') continue
      var cs = getComputedStyle(e), bg = rgb(cs.backgroundColor), fg = rgb(cs.color)
      if (bg.a > 0.5) { if (lum(bg) > 0.8) { marks.push([e, 'r-box']); if (!/^(TR|TD|TBODY|TABLE)$/i.test(e.nodeName) && e.textContent.length < 400) marks.push([e, 'r-keep']) } else { e.setAttribute('data-dark', ''); continue } }
      if (e.closest('[data-dark]')) continue
      var sat = Math.max(fg.r, fg.g, fg.b) - Math.min(fg.r, fg.g, fg.b)
      if (lum(fg) > 0.3 && sat < 60) marks.push([e, 'r-dim'])
    }
    marks.forEach(function (m) { m[0].classList.add(m[1]) })
  }

  function style() {
    root.style.setProperty('--r-box', S.box); root.style.setProperty('--r-dim', S.dim)
    root.style.setProperty('--r-warm', S.warm)
    root.classList.toggle('left', !S.justify)
    root.classList.toggle('f-user', S.font === 'user')
    root.style.setProperty('--r-bg', S.bg); root.style.setProperty('--r-fg', S.fg)
    root.style.setProperty('--r-link', S.link); root.style.setProperty('--r-lh', S.lh)
    root.style.fontSize = S.size + 'px'
    root.classList.toggle('f-serif', S.font === 'serif')
    root.classList.toggle('f-sans', S.font === 'sans')
    root.classList.toggle('night', !!S.night)
  }

  function layout() {
    var vw = root.clientWidth, vh = root.clientHeight
    var two = S.two && vw > vh && vw >= 800
    var mx = S.margin, my = S.image ? 0 : 28
    if (S.image) mx = 0
    // 한 줄이 너무 길면 읽기 힘들어서 한 쪽 보기에서는 글 폭을 제한한다
    var w = vw - mx * 2
    if (!two && !S.image) w = Math.min(w, S.size * 38)
    w = Math.floor(w / 2) * 2
    var h = vh - my * 2, gap = Math.max(40, Math.floor(mx / 2) * 2)
    view.style.left = Math.floor((vw - w) / 2) + 'px'; view.style.top = my + 'px'
    view.style.width = w + 'px'; view.style.height = h + 'px'
    root.style.setProperty('--r-h', h + 'px')
    flow.style.columnGap = gap + 'px'
    flow.style.columnWidth = (two ? (w - gap) / 2 : w) + 'px'
    flow.style.columnCount = two ? 2 : 1
    step = w + gap
    // 칸이 좁아 넘치는 표만 글자를 줄이고 낱말 중간에서도 끊는다
    var tb = flow.querySelectorAll('table'), cw = parseFloat(flow.style.columnWidth)
    for (var i = 0; i < tb.length; i++) tb[i].classList.remove('r-tight')
    for (i = 0; i < tb.length; i++) if (tb[i].offsetWidth > cw + 1 || tb[i].scrollWidth > cw + 1) tb[i].classList.add('r-tight')
    slide(0)
    pages = Math.max(1, Math.ceil((flow.scrollWidth + gap - 2) / step))
    slide(-page * step)
    paint()
  }

  function rectAt(off) {
    off = Math.max(0, Math.min(off, total - 1))
    var lo = 0, hi = starts.length - 1
    while (lo < hi) { var m = (lo + hi + 1) >> 1; if (starts[m] <= off) lo = m; else hi = m - 1 }
    var r = document.createRange()
    for (var k = lo; k < Math.min(nodes.length, lo + 4); k++) {
      var i = k === lo ? off - starts[lo] : 0
      for (var j = i; j < Math.min(nodes[k].length, i + 40); j++) {
        r.setStart(nodes[k], j); r.setEnd(nodes[k], j + 1)
        var b = r.getClientRects()[0]
        if (b && b.width > 0) return b
      }
    }
    return null
  }
  function pageOfX(x) {
    return Math.max(0, Math.min(pages - 1, Math.floor((x - flow.getBoundingClientRect().left + 1) / step)))
  }
  function pageOf(off) {
    if (!total) return 0
    var b = rectAt(off)
    return b ? pageOfX(b.left) : pages - 1
  }
  /** p 쪽에서 처음 나오는 글자 위치 */
  function firstOff(p) {
    if (p <= 0) return 0
    if (p >= pages) return total
    var lo = 0, hi = total
    while (lo < hi) { var m = (lo + hi) >> 1; if (pageOf(m) >= p) hi = m; else lo = m + 1 }
    return lo
  }
  function snippet(off) {
    var s = ''
    for (var k = 0; k < nodes.length && s.length < 60; k++) {
      if (starts[k] + nodes[k].length <= off) continue
      s += nodes[k].data.slice(Math.max(0, off - starts[k])) + ' '
    }
    return s.replace(/\s+/g, ' ').trim().slice(0, 60)
  }

  function show(p, anim) {
    page = Math.max(0, Math.min(p, pages - 1))
    smooth(!!anim && S.anim)
    slide(-page * step)
  }
  function report() {
    R.page(JSON.stringify({
      path: decodeURIComponent(location.pathname), page: page, pages: pages,
      off: anchor, end: firstOff(page + 1), snip: snippet(anchor), user: byUser,
    }))
    byUser = false
  }
  /** 사용자가 쪽을 옮겼을 때: 새 쪽의 첫 글자를 기준 위치로 삼는다. */
  function moveTo(p, anim) {
    if (p < 0 || p >= pages) {
      show(page, true)
      var now = Date.now()
      if (now - leaving > 600) { leaving = now; R.edge(p < 0 ? -1 : 1) }
      return
    }
    if (byUser && hit) { hit = null; paint() }
    show(p, false)
    anchor = firstOff(page)
    if (anim && S.anim) { // 계산은 멈춘 상태에서 하고, 보이는 것만 부드럽게 넘긴다
      var from = typeof anim === 'number' ? anim : 0
      slide(-page * step + from)
      void flow.offsetWidth
      show(p, true)
    }
    report()
  }
  function elPage(id) {
    var e = id && (document.getElementById(id) || document.getElementsByName(id)[0])
    if (!e) return 0
    var b = e.getClientRects()[0] || e.getBoundingClientRect()
    return pageOfX(b.left)
  }
  function place(pos) {
    hit = pos.hit || null; paint()
    if (pos.end) moveTo(pages - 1)
    else if (pos.id) moveTo(elPage(pos.id))
    else if (pos.frac != null) moveTo(Math.min(pages - 1, Math.floor(pos.frac * pages)))
    else { anchor = Math.min(pos.off || 0, Math.max(0, total - 1)); show(pageOf(anchor)); report() }
  }
  function relayout() { layout(); show(pageOf(anchor)); report() }

  window.Reader = {
    go: function (d) { moveTo(page + d, d * step) },
    place: function (pos) { place(pos) },
    notes: function (l) { setNotes(l) },
    unselect: function () { getSelection().removeAllRanges() },
    find: function (q, paths) { find(q, paths) },
    stopFind: function () { finding++ },
    sentences: function (from) { return sentences(from) },
    /** 지금 읽는 문장 표시. s 가 없으면 지운다. */
    say: function (s, e) { say = s == null ? null : [s, e]; paint(); if (say) follow(s) },
    follow: follow,
    apply: function (s) {
      S = s; style(); relayout()
      document.fonts.ready.then(relayout)
    },
  }

  function touch() {
    var x0, y0, t0, on = false, drag = false, hadSel = false
    function selected() { var s = getSelection(); return !!s && !s.isCollapsed }
    document.addEventListener('touchstart', function (e) {
      hadSel = selected(); drag = false
      on = e.touches.length === 1 && !hadSel
      x0 = e.touches[0].clientX; y0 = e.touches[0].clientY; t0 = Date.now()
    }, { passive: true })
    document.addEventListener('touchmove', function (e) {
      if (!on || selected()) return
      var dx = e.touches[0].clientX - x0, dy = e.touches[0].clientY - y0
      if (!drag && Math.abs(dx) > 12 && Math.abs(dx) > Math.abs(dy)) drag = true
      if (drag) {
        smooth(false)
        slide(-page * step + dx)
      }
    }, { passive: true })
    document.addEventListener('touchend', function (e) {
      if (!on || !drag) return
      var dx = e.changedTouches[0].clientX - x0
      var far = Math.abs(dx) > 60 || (Math.abs(dx) > 24 && Date.now() - t0 < 250)
      if (!far) { show(page, true); return }
      var d = dx < 0 ? 1 : -1
      byUser = true
      moveTo(page + d, d * step + dx)
    }, { passive: true })
    document.addEventListener('touchcancel', function () { if (drag) show(page, true); on = false }, { passive: true })
    document.addEventListener('click', function (e) {
      var a = e.target.closest && e.target.closest('a[href]')
      if (a) { e.preventDefault(); R.link(a.href); return }
      if (hadSel || selected()) { hadSel = false; return }
      var n = noteAt(e.clientX, e.clientY)
      if (n) { R.note(String(n.id)); return }
      var r = e.clientX / root.clientWidth
      byUser = true
      if (r < 0.3) moveTo(page - 1, -step)
      else if (r > 0.7) moveTo(page + 1, step)
      else { byUser = false; R.center() }
    })
    var wait = 0, last = ''
    document.addEventListener('selectionchange', function () {
      clearTimeout(wait)
      wait = setTimeout(function () {
        var p = picked(), j = p ? JSON.stringify(p) : ''
        if (j !== last) { last = j; R.select(j) }
      }, 250)
    })
  }

  function start() {
    var cfg = JSON.parse(R.init())
    S = cfg.s
    wrap(); tag(); style(); layout(); touch()
    var done = false
    function ready() {
      if (done) return
      done = true
      layout(); setNotes(cfg.notes || []); place(cfg.pos); view.classList.add('ready')
      var w = root.clientWidth, h = root.clientHeight
      window.addEventListener('resize', function () {
        if (root.clientWidth === w && root.clientHeight === h) return
        w = root.clientWidth; h = root.clientHeight; relayout()
      })
    }
    var loaded = new Promise(function (ok) {
      if (document.readyState === 'complete') ok(); else window.addEventListener('load', ok)
    })
    Promise.all([loaded, document.fonts.ready]).then(ready)
    setTimeout(ready, 3000) // 그림·글꼴이 늦어도 3초 뒤에는 보여 준다
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start)
  else start()
})()
