/* The toolbar every report page shares: its height, the theme and text size, and stepping through the findings. */
(function (root) {
  'use strict';
  const doc = root.document;
  if (!doc) return;
  const toolbar = doc.querySelector('.report-toolbar');
  function sizeToolbar() {
    if (toolbar) doc.documentElement.style.setProperty('--report-toolbar-height', toolbar.getBoundingClientRect().height + 'px');
  }
  if (toolbar && root.ResizeObserver) new root.ResizeObserver(sizeToolbar).observe(toolbar);
  root.addEventListener('resize', sizeToolbar);
  sizeToolbar();
  // Theme and text size: applied to the page at once and remembered when the browser allows it.
  function appearance(selectId, attribute, storageKey, defaultValue) {
    const control = doc.getElementById(selectId);
    if (!control) return;
    control.value = doc.documentElement.getAttribute(attribute) || defaultValue;
    control.addEventListener('change', function () {
      if (control.value === defaultValue) doc.documentElement.removeAttribute(attribute);
      else doc.documentElement.setAttribute(attribute, control.value);
      try { root.localStorage.setItem(storageKey, control.value); } catch (e) { /* Not remembered; still applied. */ }
      sizeToolbar();
    });
  }
  appearance('report-theme', 'data-theme', 'spacepixels.report.theme', 'dark');
  appearance('report-text-size', 'data-text-size', 'spacepixels.report.textSize', 'normal');
  const select = doc.getElementById('report-finding-select');
  function syncFinding() {
    if (!select) return;
    const anchor = root.location.hash.substring(1);
    const option = Array.from(select.options).find(o => o.value === anchor);
    if (option) select.value = anchor;
    const previous = doc.getElementById('report-previous');
    const next = doc.getElementById('report-next');
    if (previous) previous.disabled = select.options.length < 2 || select.selectedIndex === 1;
    if (next) next.disabled = select.options.length < 2 || select.selectedIndex === select.options.length - 1;
  }
  function jump() {
    if (select && select.value) {
      const target = doc.getElementById(select.value);
      for (let node = target; node; node = node.parentElement) if (node.tagName === 'DETAILS') node.open = true;
      root.location.hash = select.value;
      if (target) target.scrollIntoView({block: 'start'});
      syncFinding();
    }
  }
  root.addEventListener('hashchange', syncFinding);
  syncFinding();
  if (select) select.addEventListener('change', jump);
  for (const [id, step] of [['report-previous', -1], ['report-next', 1]]) {
    const button = doc.getElementById(id);
    if (button) button.addEventListener('click', () => {
      if (!select || select.options.length < 2) return;
      select.selectedIndex = Math.max(1, Math.min(select.options.length - 1, select.selectedIndex + step));
      jump();
    });
  }
})(typeof window !== 'undefined' ? window : globalThis);
