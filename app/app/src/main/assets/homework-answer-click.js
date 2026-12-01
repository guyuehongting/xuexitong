function (expectedPage, answer) {
    if (window !== window.top) return 'skipped';
    const page = new URL(expectedPage).href;
    const destination = new URL(answer).href;
    const semantic = 'button, a, [role="button"], div[onclick]';
    const blocked = 'input, select, textarea, label, [contenteditable]:not([contenteditable="false"]), button[type="submit"], button[type="reset"]';
    const fields = 'input, select, textarea, button[type="submit"], button[type="reset"]';
    const inactive = '[inert], [hidden], [aria-hidden="true"], [aria-disabled="true"]';
    const slot = Symbol.for('profer.homework.answer.click');
    if (location.href !== page) return 'skipped';
    if (window[slot]) window.removeEventListener('click', window[slot], true);

    function answerLabel(value) {
        return value === '开始答题' || value === '继续答题';
    }
    function eligible(element) {
        if (element.closest(blocked) || element.querySelector(fields) ||
            (element.form && element.type !== 'button') ||
            element.closest(inactive) || element.matches(':disabled')) return false;
        if (!Array.from(element.getClientRects()).some(rect => rect.width > 0 && rect.height > 0)) return false;
        for (let node = element; node; node = node.parentElement) {
            const style = getComputedStyle(node);
            if (style.visibility !== 'visible' || style.display === 'none' || Number(style.opacity) === 0) return false;
        }
        return getComputedStyle(element).pointerEvents !== 'none';
    }
    function candidates() {
        const matches = Array.from(document.querySelectorAll('button, a, [role="button"], div, span')).filter(element => {
            const direct = Array.from(element.childNodes).filter(node => node.nodeType === 3)
                .map(node => node.nodeValue).join('').trim();
            const text = (element.textContent || '').trim();
            const label = (element.getAttribute('aria-label') || '').trim();
            const hasSemantic = element.matches(semantic);
            if (label && !answerLabel(label)) return false;
            if (!(hasSemantic ? answerLabel(label || text) && (!text || answerLabel(text)) :
                answerLabel(direct) && direct === text)) return false;
            if (!hasSemantic && element.closest('form')) return false;
            if ((element.matches('div[onclick]') || !hasSemantic) && !text) return false;
            return eligible(element);
        });
        const set = new Set(matches);
        return matches.filter(element => {
            for (let parent = element.parentElement; parent; parent = parent.parentElement) {
                if (set.has(parent)) return false;
            }
            return true;
        });
    }

    const handler = function (event) {
        if (!event.isTrusted || !event.cancelable || event.defaultPrevented || event.button !== 0 ||
            event.altKey || event.ctrlKey || event.metaKey || event.shiftKey || location.href !== page) return;
        const path = event.composedPath();
        const clicked = path[0];
        if (!(clicked instanceof Element) || clicked.closest(blocked)) return;
        const current = candidates();
        if (current.length !== 1 || !path.includes(current[0])) return;
        const control = current[0];
        if (!control.contains(clicked)) return;
        if (event.detail > 0) {
            const hit = document.elementFromPoint(event.clientX, event.clientY);
            if (!hit || !control.contains(hit)) return;
        }
        event.preventDefault();
        event.stopImmediatePropagation();
        location.assign(destination);
    };
    window.addEventListener('click', handler, true);
    window[slot] = handler;
    const count = candidates().length;
    return count === 1 ? 'installed' : count ? 'ambiguous' : 'missing';
}
