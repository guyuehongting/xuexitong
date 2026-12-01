function (expectedPage, answer) {
    if (window !== window.top) return 'skipped';
    const page = new URL(expectedPage).href;
    const destination = new URL(answer).href;
    const selector = 'button, a[href], [role="button"], div[onclick]';
    const slot = Symbol.for('profer.homework.answer.click');
    if (location.href !== page) return 'skipped';
    if (window[slot]) window.removeEventListener('click', window[slot], true);
    delete window[slot];

    function candidates() {
        return Array.from(document.querySelectorAll(selector)).filter(function (element) {
            if (element.matches('div[onclick]:not([role="button"])') &&
                (!(element.textContent || '').trim() || !(element.getAttribute('onclick') || '').trim())) return false;
            const label = (element.getAttribute('aria-label') || element.textContent || '').trim();
            if (label !== '开始答题' && label !== '继续答题') return false;
            if (element.closest('[inert], [hidden], [aria-hidden="true"], [aria-disabled="true"]') || element.matches(':disabled')) return false;
            if (!element.getClientRects().length) return false;
            for (let node = element; node; node = node.parentElement) {
                const style = getComputedStyle(node);
                if (style.visibility !== 'visible' || style.display === 'none' || Number(style.opacity) === 0) return false;
            }
            return getComputedStyle(element).pointerEvents !== 'none';
        });
    }

    const initial = candidates();
    if (initial.length !== 1) return initial.length ? 'ambiguous' : 'missing';
    const control = initial[0];
    const handler = function (event) {
        if (!event.isTrusted || !event.cancelable || event.defaultPrevented || event.button !== 0 ||
            event.altKey || event.ctrlKey || event.metaKey || event.shiftKey || location.href !== page) return;
        const clicked = event.composedPath()[0];
        if (!(clicked instanceof Element) || clicked.closest(selector) !== control) return;
        const current = candidates();
        if (current.length !== 1 || current[0] !== control) return;
        event.preventDefault();
        event.stopImmediatePropagation();
        location.assign(destination);
    };
    window.addEventListener('click', handler, true);
    window[slot] = handler;
    return 'installed';
}
