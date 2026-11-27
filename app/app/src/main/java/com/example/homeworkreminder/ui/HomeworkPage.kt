package com.example.homeworkreminder.ui

import java.net.URI

internal object HomeworkPage {
    const val entry = "https://i.xuexitong.com/base"
    private val readHosts = setOf("i.xuexitong.com", "mooc2-ans.xuexitong.com", "mooc1-ans.xuexitong.com")
    private val loginPath = Regex("(?i)(^|/)(login|passport|signin)[^/]*(/|$)")

    fun allowed(url: String?, reading: Boolean = false): Boolean = rejection(url, reading) == null

    private fun rejection(url: String?, reading: Boolean): String? {
        val uri = runCatching { URI(url.orEmpty()) }.getOrNull() ?: return "INVALID_URL"
        val host = uri.host?.lowercase().orEmpty()
        return when {
            !"https".equals(uri.scheme, ignoreCase = true) -> "SCHEME"
            uri.rawUserInfo != null -> "USERINFO"
            uri.port !in setOf(-1, 443) -> "PORT"
            reading && host !in readHosts -> "HOST"
            reading && loginPath.containsMatchIn(uri.path.orEmpty()) -> "LOGIN_PATH"
            !reading && listOf("xuexitong.com", "chaoxing.com").none { host == it || host.endsWith(".$it") } -> "HOST"
            else -> null
        }
    }

    const val popupTouchWindowMs = 1500L

    fun popupIgnore(active: Boolean, current: Boolean, busy: Boolean, source: String?,
                    userGesture: Boolean, touchAt: Long?, now: Long): String? = when {
        !active || !current -> "STALE"
        busy -> "BUSY"
        !allowed(source) -> "SOURCE"
        !userGesture && (touchAt == null || now - touchAt !in 0..popupTouchWindowMs) -> "NO_GESTURE"
        else -> null
    }

    fun popupRejection(url: String?, mainFrame: Boolean, method: String): String? = when {
        !mainFrame -> "MAINFRAME"
        method != "GET" -> "METHOD"
        else -> rejection(url, reading = false)
    }

    val findWorkLink = """
        (() => {
          const hosts = ['i.xuexitong.com', 'mooc2-ans.xuexitong.com', 'mooc1-ans.xuexitong.com'];
          if (location.protocol !== 'https:' || !hosts.includes(location.hostname) || (location.port && location.port !== '443')) return null;
          const visible = e => {
            if (!e.getClientRects().length) return false;
            for (let n = e; n; n = n.parentElement) {
              const s = n.ownerDocument.defaultView.getComputedStyle(n);
              if (n.hidden || s.visibility !== 'visible' || s.opacity === '0') return false;
            }
            return true;
          };
          let best = null, score = -1, documents = 0;
          const visit = (w, depth) => {
            if (++documents > 32 || depth > 5) return;
            const d = w.document;
            let pathname;
            try { pathname = decodeURIComponent(d.location.pathname); } catch (_) { return; }
            if (/(^|\/)(login|passport|signin)[^/]*(\/|$)/i.test(pathname)) return;
            for (const a of d.querySelectorAll('a[href]')) {
              if (!visible(a) || a.closest('form') || a.hasAttribute('download')) continue;
              const label = a.innerText.trim().match(/^(作业列表|我的作业|未交作业|作业)(?:\s*[（(]\d+[）)])?$/);
              if (!label) continue;
              let href;
              try { href = new URL(a.href); } catch (_) { continue; }
              const rank = (/work/i.test(href.pathname) ? 2 : 0) + (label[1] === '作业' ? 0 : 1);
              if (rank > score) { score = rank; best = {href: href.href, category: label[1]}; }
            }
            for (const frame of d.querySelectorAll('iframe, frame')) {
              if (documents >= 32) break;
              if (!visible(frame)) continue;
              try {
                const child = frame.contentWindow;
                if (child && frame.contentDocument && child.origin === w.origin) visit(child, depth + 1);
              } catch (_) { /* Cross-origin frames are not read. */ }
            }
          };
          visit(window, 0);
          return best;
        })()
    """.trimIndent()

    val extract = """
        (() => {
          const hosts = ['i.xuexitong.com', 'mooc2-ans.xuexitong.com', 'mooc1-ans.xuexitong.com'];
          const rows = []; let lists = 0, empty = 0, partial = false, limit = false, pages = false, frames = 0;
          let pending = false;
          const visible = e => {
            if (!e || !e.getClientRects().length) return false;
            for (let n = e; n; n = n.parentElement) {
              const s = n.ownerDocument.defaultView.getComputedStyle(n);
              if (n.hidden || s.display === 'none' || s.visibility !== 'visible' || s.opacity === '0') return false;
            }
            return true;
          };
          const text = e => visible(e) ? e.innerText.trim() : '';
          const state = s => {
            if (['未交','未提交','未完成','待提交','待完成','待交'].includes(s)) return 'todo';
            if (['已交','已提交','已完成','已批阅','待批阅','等待教师批阅'].includes(s)) return 'done';
            if (['已逾期','逾期','已过期','已截止','已结束'].includes(s)) return 'late';
            return 'unknown';
          };
          const listSelector = 'dl.worksList, ul, ol';
          const rowSelector = 'dt, li';
          const loginPath = /(^|\/)(login|passport|signin)[^/]*(\/|$)/i;
          const blocked = /^(系统错误|系统异常|服务暂不可用|系统繁忙|无权限|没有权限|您没有权限|访问受限|请登录|请重新登录|登录已失效|正在加载|加载中|加载失败)[。！…]*$/;
          const visit = (w, depth) => {
            if (++frames > 32 || depth > 5) { limit = true; return; }
            const d = w.document;
            if (d.readyState !== 'complete') { pending = true; return; }
            const outsideList = e => !e.closest(listSelector);
            let path;
            try { path = decodeURIComponent(d.location.pathname); }
            catch (_) { pending = true; return; }
            if (loginPath.test(path) || [...d.querySelectorAll('input[type=password]')].some(visible) ||
                [...d.querySelectorAll('[aria-busy=true], h1, h2, [role=alert], [role=status], main')].some(e =>
                  visible(e) && outsideList(e) && (e.matches('[aria-busy=true]') ||
                    (!e.querySelector(listSelector) && blocked.test(text(e)))))) {
              pending = true; return;
            }
            const candidates = d.querySelectorAll(listSelector);
            const seen = new Set();
            for (const list of candidates) {
              if (!visible(list)) continue;
              const old = list.matches('dl.worksList');
              const owned = selector => [...list.querySelectorAll(selector)].filter(e => visible(e) && e.closest(listSelector) === list);
              const children = owned(old ? 'dt' : 'li');
              if (!old && !children.some(e => e.matches('li[onclick*=goTask]'))) continue;
              lists++;
              const markers = owned('.empty, .empty-state, .no-data');
              if (!children.length && markers.some(e => /^(暂无作业|没有作业|当前没有作业)[。！]?$/.test(text(e)))) empty++;
              else if (!children.length) partial = true;
              // A visible title/status outside a recognized row means the list is incomplete.
              if (owned('h3, .right-content p, .status, [aria-busy=true]').some(e => {
                const row = e.closest(rowSelector);
                return !row || !children.includes(row) || e.matches('[aria-busy=true]');
              })) partial = true;
              for (const row of children) {
                if (seen.has(row)) continue;
                seen.add(row);
                if (!old && !row.matches('li[onclick*=goTask]')) { partial = true; continue; }
                if (rows.length >= 150) { limit = true; break; }
                const fields = selector => [...row.querySelectorAll(selector)].filter(e =>
                  visible(e) && e.closest(rowSelector) === row && e.closest(listSelector) === list);
                const title = text((old ? fields('h3') : [...fields('.right-content p'), ...fields('p')])[0]);
                const explicit = fields('.status');
                const statuses = new Set((explicit.length || !old ? explicit : fields('b')).map(e => state(text(e))));
                const status = statuses.size === 1 ? [...statuses][0] : 'unknown';
                if (!title || status === 'unknown') partial = true;
                if (title.length > 200) limit = true;
                if (title) rows.push({title: title.slice(0,200), status});
              }
              if ([...d.querySelectorAll('a[rel~=next], .pagination, .pager')].some(visible)) pages = true;
            }
            for (const frame of d.querySelectorAll('iframe, frame')) {
              if (!visible(frame)) continue;
              if (frames >= 32) { limit = true; break; }
              try {
                const child = frame.contentWindow;
                if (child && frame.contentDocument && child.origin === w.origin) visit(child, depth + 1);
                else partial = true;
              } catch (_) { partial = true; }
            }
          };
          if (location.protocol !== 'https:' || !hosts.includes(location.hostname) || (location.port && location.port !== '443')) return null;
          visit(window, 0);
          return {rows, lists, empty, partial, limit, pages, pending};
        })()
    """.trimIndent()
}

internal class PageReadVersion {
    private var version = 0L
    fun next(): Long = ++version
    fun current(ticket: Long): Boolean = ticket == version
}
