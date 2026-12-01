/**
 * 只接管本次作业详情里唯一的原「开始答题／继续答题」控件。
 * 站点用的是 input[type=button]（无 href、不在表单）：原位换成不带站点事件的安全控件，
 * 点击后转到站点自己给出的同作业答题页；其他形态（a/button/div）沿用委托监听。
 * 返回值只带固定状态，不含地址。
 */
function (expectedPage, answer) {
    if (window !== window.top) return 'skipped';
    const page = new URL(expectedPage).href;
    const destination = new URL(answer).href;
    const semantic = 'button, a, [role="button"], div[onclick]';
    // input 只放行 type=button 且不在表单里；提交类一律不碰。
    const notControl = 'select, textarea, label, [contenteditable]:not([contenteditable="false"]),' +
        ' button[type="submit"], button[type="reset"], input[type="submit"], input[type="reset"],' +
        ' input[type="image"], input[type="file"], input[type="checkbox"], input[type="radio"]';
    const fields = 'input, select, textarea, button[type="submit"], button[type="reset"]';
    const inactive = '[inert], [hidden], [aria-hidden="true"], [aria-disabled="true"]';
    const slot = Symbol.for('profer.homework.answer.click');
    const replacedMarker = 'data-profer-answer-control';
    if (location.href !== page) return 'skipped';
    if (window[slot]) window.removeEventListener('click', window[slot], true);

    function answerLabel(value) {
        return value === '开始答题' || value === '继续答题';
    }
    function inputControl(element) {
        return element.tagName === 'INPUT' && element.getAttribute('type') === 'button';
    }
    function eligible(element) {
        if (element.closest(notControl) || element.closest(inactive) || element.matches(':disabled')) return false;
        if (!inputControl(element) && (element.querySelector(fields) || (element.form && element.type !== 'button'))) return false;
        if (inputControl(element) && (element.form || element.disabled)) return false;
        if (!Array.from(element.getClientRects()).some(rect => rect.width > 0 && rect.height > 0)) return false;
        for (let node = element; node; node = node.parentElement) {
            const style = getComputedStyle(node);
            if (style.visibility !== 'visible' || style.display === 'none' || Number(style.opacity) === 0) return false;
        }
        return getComputedStyle(element).pointerEvents !== 'none';
    }
    function matchesLabel(element) {
        if (inputControl(element)) return answerLabel((element.value || element.getAttribute('value') || '').trim());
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
        return true;
    }
    function candidates() {
        const matches = Array.from(document.querySelectorAll('button, a, input[type="button"], [role="button"], div, span'))
            .filter(element => matchesLabel(element) && eligible(element));
        const set = new Set(matches);
        return matches.filter(element => {
            for (let parent = element.parentElement; parent; parent = parent.parentElement) {
                if (set.has(parent)) return false;
            }
            return true;
        });
    }
    // 原位替换：复制除事件属性外的全部属性，站点事件随之消失；失败就保留原控件。
    function replace(element) {
        if (!inputControl(element) || element.hasAttribute(replacedMarker)) return false;
        try {
            const safe = document.createElement('input');
            for (const attribute of Array.from(element.attributes)) {
                if (/^on/i.test(attribute.name) || attribute.name === replacedMarker) continue;
                safe.setAttribute(attribute.name, attribute.value);
            }
            safe.setAttribute('type', 'button');
            safe.setAttribute(replacedMarker, '1');
            if (!element.parentNode) return false;
            element.parentNode.replaceChild(safe, element);
            return true;
        } catch (_) {
            return false;
        }
    }
    const handler = function (event) {
        if (!event.isTrusted || !event.cancelable || event.defaultPrevented || event.button !== 0 ||
            event.altKey || event.ctrlKey || event.metaKey || event.shiftKey || location.href !== page) return;
        const path = event.composedPath();
        const clicked = path[0];
        if (!(clicked instanceof Element) || clicked.closest(notControl)) return;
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
    const found = candidates();
    const replaced = found.length === 1 && replace(found[0]);
    return `${found.length === 1 ? 'installed' : found.length ? 'ambiguous' : 'missing'}:${replaced ? 'replaced' : 'kept'}`;
}
