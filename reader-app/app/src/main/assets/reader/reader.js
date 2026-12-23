/* 장(XHTML) 하나를 화면 크기의 쪽으로 나눠 보여 준다. 앱과는 R(자바스크립트 인터페이스)로 주고받는다.
   위치는 '장 안에서 몇 번째 글자'로 기억해서 글자 크기·화면 방향이 바뀌어도 같은 문장으로 돌아간다. */
(function () {
  'use strict'
  var S, view, flow, step = 1, pages = 1, page = 0, anchor = 0
  var nodes = [], starts = [], total = 0, leaving = 0
  var root = document.documentElement

  function wrap() {
    view = document.createElement('div'); view.id = 'r-view'
    flow = document.createElement('div'); flow.id = 'r-flow'
    while (document.body.firstChild) flow.appendChild(document.body.firstChild)
    view.appendChild(flow); document.body.appendChild(view)
    var warm = document.createElement('div'); warm.id = 'r-warm'; document.body.appendChild(warm)
    var w = document.createTreeWalker(flow, NodeFilter.SHOW_TEXT), t
    while ((t = w.nextNode())) {
      if (!/\S/.test(t.data)) continue
      nodes.push(t); starts.push(total); total += t.length
    }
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
    var save = flow.style.transform
    flow.style.transform = 'none'
    pages = Math.max(1, Math.ceil((flow.scrollWidth + gap - 2) / step))
    flow.style.transform = save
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
    flow.classList.toggle('anim', !!anim && S.anim)
    flow.style.transform = 'translate3d(' + (-page * step) + 'px,0,0)'
  }
  function report() {
    R.page(JSON.stringify({
      path: decodeURIComponent(location.pathname), page: page, pages: pages,
      off: anchor, end: firstOff(page + 1), snip: snippet(anchor),
    }))
  }
  /** 사용자가 쪽을 옮겼을 때: 새 쪽의 첫 글자를 기준 위치로 삼는다. */
  function moveTo(p, anim) {
    if (p < 0 || p >= pages) {
      show(page, true)
      var now = Date.now()
      if (now - leaving > 600) { leaving = now; R.edge(p < 0 ? -1 : 1) }
      return
    }
    show(p, false)
    anchor = firstOff(page)
    if (anim && S.anim) { // 계산은 멈춘 상태에서 하고, 보이는 것만 부드럽게 넘긴다
      var from = typeof anim === 'number' ? anim : 0
      flow.style.transform = 'translate3d(' + (-page * step + from) + 'px,0,0)'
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
    if (pos.end) moveTo(pages - 1)
    else if (pos.id) moveTo(elPage(pos.id))
    else if (pos.frac != null) moveTo(Math.min(pages - 1, Math.floor(pos.frac * pages)))
    else { anchor = Math.min(pos.off || 0, Math.max(0, total - 1)); show(pageOf(anchor)); report() }
  }
  function relayout() { layout(); show(pageOf(anchor)); report() }

  window.Reader = {
    go: function (d) { moveTo(page + d, d * step) },
    place: function (pos) { place(pos) },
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
        flow.classList.remove('anim')
        flow.style.transform = 'translate3d(' + (-page * step + dx) + 'px,0,0)'
      }
    }, { passive: true })
    document.addEventListener('touchend', function (e) {
      if (!on || !drag) return
      var dx = e.changedTouches[0].clientX - x0
      var far = Math.abs(dx) > 60 || (Math.abs(dx) > 24 && Date.now() - t0 < 250)
      if (!far) { show(page, true); return }
      var d = dx < 0 ? 1 : -1
      moveTo(page + d, d * step + dx)
    }, { passive: true })
    document.addEventListener('touchcancel', function () { if (drag) show(page, true); on = false }, { passive: true })
    document.addEventListener('click', function (e) {
      var a = e.target.closest && e.target.closest('a[href]')
      if (a) { e.preventDefault(); R.link(a.href); return }
      if (hadSel || selected()) { hadSel = false; return }
      var r = e.clientX / root.clientWidth
      if (r < 0.3) moveTo(page - 1, -step)
      else if (r > 0.7) moveTo(page + 1, step)
      else R.center()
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
      layout(); place(cfg.pos); view.classList.add('ready')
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
