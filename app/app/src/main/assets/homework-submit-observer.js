function (token) {
    if (window !== window.top) return;
    var SUCCESS = '\u63d0\u4ea4\u6210\u529f';
    var FAILURE = '\u63d0\u4ea4\u5931\u8d25';

    function alertSpan() { return document.getElementById('alertSpan'); }
    function textOf(node) { return node ? (node.textContent || '').trim() : ''; }

    var failureReported = false;
    var observer = new MutationObserver(function () {
        var current = textOf(alertSpan());
        if (current === SUCCESS) {
            observer.disconnect();
            console.error('PROFER_PROBE:SUBMIT_OK:' + token);
        } else if (!failureReported && current.indexOf(FAILURE) !== -1) {
            // 失败不退出页面，只回传一次；观察器继续等活动，成功仍能被捕获。
            failureReported = true;
            console.error('PROFER_PROBE:SUBMIT_FAIL:' + token);
        }
    });

    // 只盯站点的提示节点，避免在富文本答题页上监听整棵文档。
    function attach() {
        var span = alertSpan();
        if (!span) return false;
        observer.observe(span, { childList: true, characterData: true, subtree: true });
        return true;
    }

    if (!attach()) {
        // 提示节点可能晚于脚本出现：只等节点创建，不做全文档监听。
        var waiter = new MutationObserver(function () {
            if (attach()) waiter.disconnect();
        });
        waiter.observe(document.documentElement, { childList: true, subtree: true });
    }
}
