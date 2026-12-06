// Minimal stand-alone renderer for the *.dc.html design boards, so they open in any browser
// without the design tool. It supports what these boards use: a <script data-dc-script> class
// extending DCLogic with renderVals()/setState, {{ path }} substitution in text and attributes,
// <sc-for list="{{ items }}" as="x"> loops and onClick="{{ fn }}" handlers.
(function () {
  class DCLogic {
    constructor(props) { this.props = props || {}; this.state = {}; }
    setState(patch) { Object.assign(this.state, patch); render(); }
    renderVals() { return {}; }
  }
  window.DCLogic = DCLogic;

  let root, template, comp;

  const get = (scope, path) => path.trim().split('.').reduce((o, k) => (o == null ? o : o[k]), scope);
  const whole = (s) => { const m = /^\s*\{\{([^}]+)\}\}\s*$/.exec(s || ''); return m ? m[1] : null; };
  const fill = (s, scope) => s.replace(/\{\{([^}]+)\}\}/g, (_, p) => { const v = get(scope, p); return v == null ? '' : String(v); });

  function apply(node, scope) {
    if (node.nodeType === 3) { if (node.nodeValue.includes('{{')) node.nodeValue = fill(node.nodeValue, scope); return; }
    if (node.nodeType !== 1) return;
    if (node.tagName === 'SC-FOR') {
      const items = get(scope, whole(node.getAttribute('list')) || '') || [];
      const as = node.getAttribute('as') || 'item';
      const frag = document.createDocumentFragment();
      for (const it of items) {
        for (const child of Array.from(node.childNodes)) {
          const c = child.cloneNode(true);
          apply(c, Object.assign({}, scope, { [as]: it }));
          frag.appendChild(c);
        }
      }
      node.replaceWith(frag);
      return;
    }
    for (const a of Array.from(node.attributes)) {
      if (!a.value.includes('{{')) continue;
      if (/^on/i.test(a.name)) {
        const fn = get(scope, whole(a.value) || '');
        node.removeAttribute(a.name);
        if (typeof fn === 'function') node.addEventListener(a.name.slice(2).toLowerCase(), fn);
      } else node.setAttribute(a.name, fill(a.value, scope));
    }
    for (const c of Array.from(node.childNodes)) apply(c, scope);
  }

  function render() {
    const fresh = template.cloneNode(true);
    const scope = comp ? Object.assign({}, comp.state, comp.renderVals()) : {};
    apply(fresh, scope);
    root.replaceChildren(...fresh.childNodes);
  }

  document.addEventListener('DOMContentLoaded', () => {
    root = document.querySelector('x-dc');
    if (!root) return;
    template = root.cloneNode(true);
    const src = document.querySelector('script[data-dc-script]');
    if (src) {
      const Component = new Function('DCLogic', src.textContent + '\n;return Component;')(DCLogic);
      comp = new Component({});
    }
    render();
  });
})();
