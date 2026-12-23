/* The fixed-camera report: when outlines are drawn, and the page that shows a whole frame. */
(function (root) {
  'use strict';
  const doc = root.document;
  if (!doc) return;

  // Outlines on mouse-over or always, remembered and shared by the report and the frame page.
  const OUTLINES = 'spacepixels.transients.outlines';
  const outlines = doc.getElementById('report-outlines');
  function showOutlines(value) {
    if (value === 'on') doc.documentElement.setAttribute('data-outlines', 'on');
    else doc.documentElement.removeAttribute('data-outlines');
    if (outlines) outlines.value = value === 'on' ? 'on' : 'hover';
  }
  try { showOutlines(root.localStorage.getItem(OUTLINES)); } catch (e) { showOutlines('hover'); }
  if (outlines) outlines.addEventListener('change', () => {
    showOutlines(outlines.value);
    try { root.localStorage.setItem(OUTLINES, outlines.value); } catch (e) { /* Not remembered; still applied. */ }
  });
  root.addEventListener('storage', event => { if (event.key === OUTLINES) showOutlines(event.newValue); });

  // Keep the measured pixels separate from the outline reused on neighbouring exposures.
  const PIXELS = 'spacepixels.transients.pixels';
  const pixels = doc.getElementById('report-pixels');
  function showPixels(value) {
    const mode = value === 'on' || value === 'off' ? value : 'hover';
    doc.documentElement.setAttribute('data-pixels', mode);
    if (pixels) pixels.value = mode;
  }
  try { showPixels(root.localStorage.getItem(PIXELS)); } catch (e) { showPixels('hover'); }
  if (pixels) pixels.addEventListener('change', () => {
    showPixels(pixels.value);
    try { root.localStorage.setItem(PIXELS, pixels.value); } catch (e) { /* Session only. */ }
  });
  root.addEventListener('storage', event => { if (event.key === PIXELS) showPixels(event.newValue); });

  // Compare the same camera coordinates. Only one preview plays, and only on request.
  let stopBlink = null;
  doc.querySelectorAll('.blink-pick').forEach(button => {
    button.addEventListener('click', () => {
      const wasPlaying = button.getAttribute('aria-pressed') === 'true';
      if (stopBlink) stopBlink();
      if (wasPlaying) return;
      const card = button.closest('.night-pick');
      const target = card.querySelector('img');
      const original = target.src;
      const images = Array.from(doc.getElementById(button.dataset.event).querySelectorAll('.cutout img'));
      let i = 0;
      button.setAttribute('aria-pressed', 'true');
      button.textContent = 'Stop';
      const timer = root.setInterval(() => {
        if (doc.hidden || !card.getClientRects().length) { stopBlink(); return; }
        target.src = images[i].src;
        i = (i + 1) % images.length;
      }, 500);
      stopBlink = () => {
        root.clearInterval(timer);
        target.src = original;
        button.setAttribute('aria-pressed', 'false');
        button.textContent = 'Blink';
        stopBlink = null;
      };
    });
  });
  root.addEventListener('pagehide', () => { if (stopBlink) stopBlink(); });

  // The frame page. Its address names the frame and the event to look at: #frame=12&event=E5.
  const data = doc.getElementById('frame-data');
  if (!data) return;
  const frames = JSON.parse(data.textContent);
  if (!frames.length) return;
  const element = id => doc.getElementById(id);
  const stage = element('frame-stage'), holder = element('frame-holder'), image = element('frame-image');
  const marks = element('frame-marks'), select = element('frame-select'), zoom = element('frame-zoom');
  const chips = element('frame-events'), back = element('frame-back'), report = back.getAttribute('href');
  let current = null, focused = null;

  function go(frame, eventId) {
    root.location.replace('#frame=' + frame.frame + (eventId ? '&event=' + eventId : ''));
  }

  function step(by) {
    go(frames[Math.max(0, Math.min(frames.length - 1, frames.indexOf(current) + by))]);
  }

  /** Screen pixels for each pixel of the frame. */
  function scale() {
    const chosen = Number(zoom.value);
    return chosen > 0 ? chosen : Math.min(stage.clientWidth / current.width, stage.clientHeight / current.height);
  }

  /** The outlines at the picture's present size, as far from the event as in the report (EventOutline.margin). */
  function drawMarks() {
    const s = scale(), margin = Math.max(6, 8 / s), size = 12 / s;
    marks.setAttribute('viewBox', '0 0 ' + current.width + ' ' + current.height);
    marks.innerHTML = current.events.map(e => {
      const r = margin + e.spread, cos = Math.cos(e.degrees * Math.PI / 180), sin = Math.sin(e.degrees * Math.PI / 180);
      // The name above the outline's middle, or above the upper end of a steep one.
      const steep = Math.abs(sin) > Math.abs(cos), up = sin > 0 ? -e.half : e.half;
      const x = steep ? e.x + up * cos : e.x, y = (steep ? e.y + up * sin - r : e.y - r / Math.abs(cos)) - 0.4 * margin;
      return `<g class="outline ${e.kind}${focused && focused !== e.id ? ' other' : ''}"><rect x="${-e.half - r}" y="${-r}" `
        + `width="${2 * (e.half + r)}" height="${2 * r}" rx="${r}" transform="translate(${e.x} ${e.y}) rotate(${e.degrees})"/>`
        + `<text x="${x}" y="${Math.max(size, y)}" font-size="${size}">${e.id}</text></g>`;
    }).join('');
  }

  /** Sizes the picture, keeping the frame position (x, y), or its middle, in the middle of the window. */
  function layout(x, y) {
    const s = scale();
    holder.style.width = Math.round(current.width * s) + 'px';
    holder.classList.toggle('zoomed', Number(zoom.value) > 0);
    holder.classList.toggle('pixels', s >= 2);
    drawMarks();
    if (Number(zoom.value) > 0) {
      stage.scrollLeft = (x === undefined ? current.width / 2 : x) * s - stage.clientWidth / 2;
      stage.scrollTop = (y === undefined ? current.height / 2 : y) * s - stage.clientHeight / 2;
    }
  }

  function show() {
    const address = new URLSearchParams(root.location.hash.substring(1));
    const frame = frames.find(f => f.frame === Number(address.get('frame'))) || frames[0];
    const event = frame.events.find(e => e.id === address.get('event'));
    focused = event ? event.id : null;
    if (frame !== current) {
      current = frame;
      const layer = element('frame-pixels');
      layer.setAttribute('viewBox', '0 0 ' + frame.width + ' ' + frame.height);
      layer.innerHTML = frame.events.map(e => '<path d="' + e.pixels + '"/>').join('');
      image.src = frame.view;
      image.width = frame.width;
      image.height = frame.height;
      image.alt = 'Frame ' + frame.frame;
      element('frame-picture').href = frame.view;
      element('frame-original').href = frame.original;
      element('frame-original').title = frame.file;
      doc.title = 'Frame ' + frame.frame + ' · ' + frame.file;
      chips.textContent = '';
      for (const e of frame.events) {
        const chip = doc.createElement('button');
        chip.type = 'button';
        chip.className = 'id-link event-chip ' + e.kind;
        chip.dataset.event = e.id;
        chip.textContent = e.id + ' · ' + e.name;
        chip.title = 'Zoom to this event';
        chip.addEventListener('click', () => {
          if (Number(zoom.value) < 2) zoom.value = '2';
          go(frame, e.id);
          focused = e.id;
          layout(e.x, e.y);
        });
        // Pointing at an event's button shows where it is.
        for (const on of ['mouseenter', 'focus']) chip.addEventListener(on, () => holder.classList.add('show'));
        for (const off of ['mouseleave', 'blur']) chip.addEventListener(off, () => holder.classList.remove('show'));
        chips.appendChild(chip);
      }
      select.value = String(frame.frame);
      element('frame-previous').disabled = frame === frames[0];
      element('frame-next').disabled = frame === frames[frames.length - 1];
      layout(event && event.x, event && event.y);
    }
    for (const chip of chips.children) chip.classList.toggle('focused', chip.dataset.event === focused);
    const target = focused || (frame.events.length ? frame.events[0].id : null);
    back.href = report + (target ? '#' + target.toLowerCase() : '');
    drawMarks();
  }

  for (const frame of frames) {
    const option = doc.createElement('option');
    option.value = String(frame.frame);
    option.textContent = frame.frame + ' · ' + frame.time + (frame.events.length ? ' · ' + frame.events.map(e => e.id).join(', ') : '');
    select.appendChild(option);
  }
  select.addEventListener('change', () => go(frames.find(f => String(f.frame) === select.value)));
  element('frame-previous').addEventListener('click', () => step(-1));
  element('frame-next').addEventListener('click', () => step(1));
  zoom.addEventListener('change', () => {
    const event = current.events.find(e => e.id === focused);
    layout(event && event.x, event && event.y);
  });
  holder.addEventListener('click', event => {
    const box = holder.getBoundingClientRect(), s = scale();
    const x = (event.clientX - box.left) / s, y = (event.clientY - box.top) / s;
    zoom.value = Number(zoom.value) > 0 ? '0' : '1';
    layout(x, y);
  });
  doc.addEventListener('keydown', event => {
    if (event.target.tagName === 'SELECT' || event.ctrlKey || event.altKey || event.metaKey || Number(zoom.value) > 0) return;
    if (event.key === 'ArrowLeft') step(-1);
    else if (event.key === 'ArrowRight') step(1);
  });
  root.addEventListener('resize', () => layout());
  root.addEventListener('hashchange', show);
  show();
})(typeof window !== 'undefined' ? window : globalThis);
