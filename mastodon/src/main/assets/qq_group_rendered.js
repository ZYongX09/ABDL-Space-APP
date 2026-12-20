(function () {
    'use strict';
    const unavailable = {state: 'unavailable'}, loading = {state: 'loading'}, blocked = {state: 'blocked'};
    const diagnostic = __QQ_READER_DIAGNOSTICS__;
    let failure = 'unexpected';
    const status = (result, reason) => diagnostic ? {state: result.state, diagnostic: reason} : result;
    function abort(reason) { failure = reason; throw unavailable; }
    try {
        const expected = __EXPECTED_HREF__;
        if (window.top !== window) return status(unavailable, 'document_mismatch');
        // WebView.getUrl() can lag location.href by one callback. Read nothing until native validates the new address.
        if (location.href !== expected) {
            const samePath = location.href.split(/[?#]/, 1)[0] === expected.split(/[?#]/, 1)[0];
            return status(samePath ? {state: 'location_changed'} : unavailable, 'document_mismatch');
        }
        if (!document.body) return status(loading, 'body_missing');

        // One bounded layout snapshot per poll. Never use a container's textContent/innerHTML:
        // those also include hidden descendants, templates and unrendered application data.
        const width = window.innerWidth, height = window.innerHeight, scroll = window.pageYOffset;
        if (!(width > 0 && height > 0)) return status(loading, 'viewport_missing');
        const viewport = {left: 0, top: 0, right: width, bottom: height};
        const page = {left: 0, top: -scroll, right: width,
            bottom: Math.max(height, document.documentElement.scrollHeight - scroll)};
        const elements = [], runs = [], decorations = [];
        let steps = 4096, visits = 2048, characters = 24576, attributes = 65536;
        const range = document.createRange();
        const has = (n, cls) => n.el.classList.contains(cls);
        const inside = (n, root) => root && root.index <= n.index && n.index < root.end;
        const only = list => list.length === 1 ? list[0] : null;
        const digits = s => s.replace(/[０-９]/g, c => String.fromCharCode(c.charCodeAt(0) - 0xfee0));
        const overlaps = (a, b) => a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top;
        const fits = (a, b) => a.left >= b.left && a.right <= b.right && a.top >= b.top && a.bottom <= b.bottom;
        const boxOf = r => r.width > 0 && r.height > 0 && Number.isFinite(r.width + r.height);
        const attr = (el, key) => {
            const s = el.getAttribute(key) || '';
            if (s.length > 8192 || (attributes -= s.length) < 0) abort('attribute_limit');
            return s;
        };
        const sameLine = (a, b) => Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top) >= Math.min(a.height, b.height) * 0.5;
        function owner(n, cls) {
            for (; n; n = n.parent) if (has(n, cls)) return n;
            return null;
        }
        function childClip(clip, box, style) {
            const x = /^(hidden|clip|scroll|auto)$/.test(style.overflowX);
            const y = /^(hidden|clip|scroll|auto)$/.test(style.overflowY);
            return {left: x ? Math.max(clip.left, box.left) : clip.left,
                right: x ? Math.min(clip.right, box.right) : clip.right,
                top: y ? Math.max(clip.top, box.top) : clip.top,
                bottom: y ? Math.min(clip.bottom, box.bottom) : clip.bottom};
        }
        function verificationControl(el, tag) {
            if (tag === 'INPUT' && attr(el, 'type').toLowerCase() === 'password') return true;
            const id = attr(el, 'id') + ' ' + attr(el, 'class');
            if (/captcha|(?:^|[\s_-])(?:verify|verification|security-check)(?:$|[\s_-])/i.test(id)) return true;
            if (!/^(IFRAME|INPUT|BUTTON|IMG|DIALOG)$/.test(tag) && !/^(button|dialog|slider)$/.test(attr(el, 'role'))) return false;
            const label = ['aria-label', 'title', 'placeholder', 'alt'].map(k => attr(el, k)).join(' ');
            return /验证码|安全验证|人机验证|滑块验证|身份验证|captcha/i.test(label) || attr(el, 'autocomplete') === 'one-time-code';
        }
        function stopMessage(s) {
            return /^(?:(?:该|此)?群(?:聊)?(?:已被封禁|不存在|已解散|已被解散)|(?:该|此)?(?:邀请)?链接(?:已失效|已过期|无效)|(?:网络|系统|页面|加载|访问)(?:异常|错误|失败|受限)|(?:访问|操作)(?:过于)?频繁|请求出错|页面出错了|请稍后再试|(?:请先?|点击|请点击)?(?:完成|进行|通过|输入)?(?:验证码|安全验证|人机验证|滑块验证|身份验证|验证)|请拖动滑块.{0,20}验证|请(?:先|重新)?登录(?:QQ)?(?:后(?:查看|重试|继续))?)[！!。]?$/.test(s);
        }
        function ellipsizedTitle(n, box, clip) {
            const heading = owner(n, 'group-name');
            if (!heading || box.left < clip.left - 1 || !overlaps(box, clip) ||
                Math.min(box.bottom, clip.bottom) - Math.max(box.top, clip.top) < box.height * .8 ||
                clip.right - box.left < Math.min(box.width, parseFloat(n.style.fontSize) || 12)) return false;
            for (let p = n; p !== heading.parent; p = p.parent) {
                if (p.style.textOverflow === 'ellipsis' && p.style.overflowX === 'hidden' && p.box.right === clip.right) return true;
            }
            return false;
        }
        function readText(t, n, clip) {
            const style = n.style;
            if (style.visibility !== 'visible' || parseFloat(style.fontSize) === 0 ||
                /^(?:transparent|rgba\([^)]*,\s*0\))$/.test(style.webkitTextFillColor || style.color)) return;
            if (t.length > 8192 || (characters -= t.length) < 0) abort('text_limit');
            range.selectNodeContents(t);
            const box = range.getBoundingClientRect();
            if (!boxOf(box) || (!fits(box, clip) && !ellipsizedTitle(n, box, clip))) return;
            const text = t.data;
            const wrapped = /[0-9０-９]/.test(text) && range.getClientRects && range.getClientRects().length > 1;
            runs.push({parent: n, box: box, text: text, wrapped: wrapped});
            n.text += text;
        }
        function visit(el, parent, depth, clip, alpha) {
            if (depth > 36) abort('depth_limit');
            const tag = el.tagName.toUpperCase();
            if (/^(HEAD|SCRIPT|STYLE|TEMPLATE|NOSCRIPT|LINK|META|SOURCE|TRACK)$/.test(tag)) return null;
            const style = window.getComputedStyle(el);
            alpha *= Number(style.opacity);
            if (el.hidden || style.display === 'none' || style.visibility === 'collapse' || !(alpha > 0.01) ||
                style.contentVisibility === 'hidden' || (style.clip && style.clip !== 'auto') ||
                (style.clipPath && style.clipPath !== 'none') || /opacity\(0(?:%|\.0+)?\)/.test(style.filter)) return null;
            const box = el.getBoundingClientRect();
            if (style.position === 'fixed') clip = viewport;
            const visible = style.visibility === 'visible' && boxOf(box) && overlaps(box, clip);
            const leaf = /^(IFRAME|OBJECT|EMBED|INPUT|TEXTAREA|SELECT|CANVAS|VIDEO|AUDIO|SVG|IMG)$/.test(tag);
            if (!visible && leaf) return null;
            if ((visible || style.display === 'contents') && verificationControl(el, tag)) { failure = 'verification_control'; throw blocked; }
            if (attr(el, 'aria-hidden') === 'true') {
                decorations.push(box);
                return null;
            }
            const n = {el: el, parent: parent, tag: tag, style: style, box: box, alpha: alpha, clip: clip,
                index: elements.length, from: runs.length, kids: [], text: tag === 'BR' ? '\n' : ''};
            elements.push(n);
            // Do not inspect subdocuments, controls, vector artwork or their fallback content.
            if (!leaf) {
                // A display:contents wrapper has no clipping box; a zero-size wrapper can still have visible overflow.
                if (tag !== 'HTML' && tag !== 'BODY' && style.display !== 'contents') clip = childClip(clip, box, style);
                for (let c = el.firstChild; c; c = c.nextSibling) {
                    if (--steps < 0) abort('node_limit');
                    if (c.nodeType !== 1 && c.nodeType !== 3) continue;
                    if (--visits < 0) abort('node_limit');
                    if (c.nodeType === 3) { readText(c, n, clip); continue; }
                    const child = visit(c, n, depth + 1, clip, alpha);
                    if (!child) continue;
                    n.kids.push(child);
                    const block = /^(block|flex|grid|list-item|table-row)$/.test(child.style.display);
                    if (child.text) n.text += block ? '\n' + child.text + '\n' : child.text;
                }
            }
            if (!visible && !n.kids.length && n.from === runs.length && tag !== 'BR') {
                elements.pop();
                return null;
            }
            if (!visible && style.display !== 'contents' && verificationControl(el, tag)) { failure = 'verification_control'; throw blocked; }
            n.to = runs.length;
            n.end = elements.length;
            n.flat = n.text.replace(/\s/g, '');
            n.local = n.flat && !n.kids.some(k => k.flat === n.flat);
            if (n.local && n.flat.length <= 64 && !owner(n, 'group-name') && !owner(n, 'group-description__content') && stopMessage(n.flat)) {
                failure = 'page_stop_notice';
                throw /验证|登录/.test(n.flat) ? blocked : unavailable;
            }
            if (n.flat && has(n, 'q-blank-page__title') && owner(n, 'q-blank-page')) abort('page_error_notice');
            return n;
        }
        visit(document.documentElement, null, 0, page, 1);

        const frames = elements.filter(n => has(n, 'group-v2'));
        if (!frames.length) return status(loading, 'group_frame_missing');
        const frame = only(frames);
        if (!frame) return status(loading, 'group_frame_ambiguous');
        const content = elements.slice(frame.index + 1, frame.end);
        const cards = content.filter(n => has(n, 'group-base-info'));
        if (!cards.length) return status(loading, 'group_card_missing');
        const card = only(cards);
        if (!card) return status(loading, 'group_card_ambiguous');
        const busy = n => attr(n.el, 'aria-busy') === 'true';
        if (busy(frame) || busy(card)) return status(loading, 'group_card_pending');
        const profile = content.filter(n => inside(n, card) && n !== card);
        const names = profile.filter(n => has(n, 'group-name'));
        const prefix = /^(?:QQ\s*)?群号(?:\s*[:：]\s*|\s+)/;
        const codes = profile.filter(n => has(n, 'normal-code') || has(n, 'lianghao-code'));
        // If one class changed, require both the other identity anchor and a literal group-number label.
        if (!codes.length) {
            for (const n of profile) {
                if (n.local && !has(n, 'detail-info') && owner(n, 'detail-info') && prefix.test(n.text.trim())) codes.push(n);
            }
        }
        if (names.length > 1 || codes.length > 1) return status(loading, 'identity_ambiguous');
        const code = only(codes);
        let title = only(names);
        // A renamed title must still be the sole heading in the name row paired with this exact number.
        if (!title && code && (has(code, 'normal-code') || has(code, 'lianghao-code'))) {
            const row = only(profile.filter(n => has(n, 'name-row')));
            const detailRow = owner(code, 'detail-info');
            if (row && detailRow && row.parent === detailRow.parent && has(row.parent, 'text-info') &&
                row.end <= detailRow.index && !busy(row) && !interactive(row)) {
                const heading = only(profile.filter(n => inside(n, row) && (/^H[1-3]$/.test(n.tag) || attr(n.el, 'role') === 'heading')));
                if (heading && heading.flat === row.flat && !interactive(heading) &&
                    !profile.some(n => inside(n, row) && (interactive(n) || has(n, 'member-count') || has(n, 'detail-info')))) title = heading;
            }
        }
        if (!title || !code || !title.flat || !code.flat) {
            const missingTitle = !title || !title.flat, missingCode = !code || !code.flat;
            return status(loading, missingTitle && missingCode ? 'identity_missing' : missingTitle ? 'name_missing' : 'number_missing');
        }
        const detail = owner(code, 'detail-info') || (prefix.test(code.text.trim()) ? code.parent : null);
        const unrelated = n => owner(n, 'group-description__content') || owner(n, 'member-distribution') || owner(n, 'member-count');
        if (unrelated(title) || unrelated(code) || inside(code, title) || inside(title, code)) return status(unavailable, 'identity_scope');
        if (!detail || detail === card || !inside(detail, card) || inside(title, detail) || inside(detail, title) ||
            owner(title, 'text-info') !== owner(code, 'text-info')) return status(loading, 'identity_scope');

        // Flex/grid items can be blockified by CSS. Only join digit fragments that touch in reading order.
        function fieldText(parts) {
            let previous = null, text = '';
            for (const r of parts) {
                if (r.wrapped) return null;
                if (previous && /[0-9０-９]$/.test(previous.text) && /^[0-9０-９]/.test(r.text)) {
                    const gap = r.box.left - previous.box.right;
                    if (!sameLine(previous.box, r.box) || gap < -1 || gap > 2) return null;
                }
                text += r.text;
                previous = r;
            }
            return text.trim();
        }

        function publicText(s, max, multiline) {
            // Keep display text, never a signed query, an inline image or a link target.
            s = s.replace(/(?:data|blob):\S+/gi, '').replace(/((?:https?:\/\/|\/\/|[\w-]+\.[a-z]{2,})[^\s?#]*)[?#]\S*/gi, '$1')
                .replace(/\?[^\s?]*=\S*/g, '').replace(/[\x00-\x08\x0b\x0c\x0e-\x1f\x7f\u202a-\u202e\u2066-\u2069]/g, '').trim();
            s = multiline ? s.replace(/\r\n?/g, '\n').replace(/[^\S\n]+/g, ' ').replace(/ *\n+ */g, '\n') : s.replace(/\s+/g, ' ');
            return s.slice(0, max).replace(/[\ud800-\udbff]$/, '').trim() || null;
        }
        const pending = /^(?:(?:正在)?(?:加载|读取|获取)(?:中)?|loading)?[.…—-]*$/i;
        const name = publicText(title.text, 120, false);
        const codeRuns = runs.slice(code.from, code.to);
        const rawNumber = fieldText(codeRuns);
        if (rawNumber === null) return status(unavailable, 'number_format');
        const number = digits(rawNumber).replace(prefix, '').replace(/\s*复制(?:群号)?$/, '').trim();
        if (busy(detail) || busy(code) || pending.test(number) || /^(?:(?:QQ\s*)?群号|\d{1,4}|0{5,20})$/.test(number))
            return status(loading, 'number_pending');
        if (!/^[1-9]\d{4,19}$/.test(number)) return status(unavailable, 'number_format');
        if (busy(title) || pending.test(title.flat)) return status(loading, 'name_pending');
        if (!name) return status(unavailable, 'name_format');
        const description = only(profile.filter(n => has(n, 'group-description__content')));

        function countValue(s, bareAllowed) {
            s = digits(s).trim().replace(/^(?:群人数|群成员|成员人数|成员)\s*[:：]\s*/, '');
            if (!bareAllowed && !/人$/.test(s)) return null;
            s = s.replace(/(?:群成员|成员|人)$/, '').trim();
            if (!/^\d{1,7}$/.test(s) && !/^\d{1,3}([ ,，\u00a0\u202f])\d{3}(?:\1\d{3})?$/.test(s)) return null;
            const value = s.replace(/\D/g, '');
            return value.length <= 7 && +value <= 1000000 && value !== number ? +value : null;
        }
        function memberCount() {
            // Parse the entire remainder of the identity row, not a substring of a range,
            // capacity, estimate or subtotal. An unlabelled number needs the known field.
            const fields = profile.filter(n => inside(n, detail) && has(n, 'member-count'));
            if (fields.length > 1 || (fields.length && inside(fields[0], code))) return null;
            const before = runs.slice(detail.from, code.from), after = runs.slice(code.to, detail.to);
            const row = before.concat(after);
            if (row.some(r => owner(r.parent, 'member-distribution'))) return null;
            const leading = fieldText(before), trailing = fieldText(after);
            if (leading === null || trailing === null) return null;
            const left = leading.replace(/(?:QQ\s*)?群号\s*[:：]?$/, '').trim().replace(/[·|｜]$/, '').trim();
            const right = trailing.replace(/^复制(?:群号)?/, '').replace(/复制(?:群号)?$/, '').trim().replace(/^[·|｜]/, '').trim();
            if (left && right) return null;
            const value = countValue(left || right, !!fields.length);
            if (value === null) return null;
            if (fields.length) {
                const field = fields[0];
                if (busy(field) || countValue(fieldText(runs.slice(field.from, field.to)) || '', true) !== value) return null;
            }
            const baseline = codeRuns.find(r => /[0-9０-９]/.test(r.text)).box;
            return row.every(r => !/[0-9０-９人]/.test(r.text) || sameLine(baseline, r.box)) ? value : null;
        }
        const result = {state: 'ready', name: name, group_number: number, member_count: memberCount(),
            description: description ? publicText(description.text, 1200, true) : null,
            avatar_url: null, cover_url: null, level: null, tags: [], created_on: null,
            distribution: [], assets: [], qr_url: null};

        // Only exact, locally grouped labels *after* the profile. Wrappers repeating
        // their child's text aren't additional headings or independent observations.
        let start = Math.max(title.end, detail.end);
        for (const n of profile) if (has(n, 'group-description__content') || has(n, 'avatar-text-area')) start = Math.max(start, n.end);
        const below = content.filter(n => n.index >= start && n.local);
        const dist = only(below.filter(n => n.flat === '成员分布'));
        const assets = only(below.filter(n => n.flat === '群资产'));
        function section(heading) {
            for (let n = heading && heading.parent; n && n !== frame && n !== card; n = n.parent) {
                if (n.kids.length > 1 && [dist, assets].filter(h => h && inside(h, n)).length === 1) return n;
            }
            return null;
        }
        const boundary = Math.min(dist ? dist.index : frame.end, assets ? assets.index : frame.end);
        const meta = below.filter(n => n.end <= boundary);
        const dateLabel = /^建群时间[:：](\d{4})([\/-])(\d{1,2})\2(\d{1,2})$/;
        const date = only(meta.filter(n => dateLabel.test(n.flat)));
        if (date) {
            const [, year, , month, day] = dateLabel.exec(date.flat);
            const iso = [year, month.padStart(2, '0'), day.padStart(2, '0')].join('-');
            const d = new Date(iso + 'T00:00:00Z');
            if (+year >= 1999 && Number.isFinite(d.getTime()) && d.toISOString().slice(0, 10) === iso) result.created_on = iso;
        }
        const level = only(meta.filter(n => /^LV\d{1,3}$/.test(n.flat)));
        if (level && (inside(level, card) || date) && (!date || level.end <= date.index)) {
            let chip = level;
            while (chip.parent !== card && chip.parent !== frame && chip.parent.flat === level.flat) chip = chip.parent;
            const row = chip.parent, chips = row.kids.filter(k => k.flat);
            if (row.index >= start && row.end <= (date ? date.index : boundary) && chips[0] === chip &&
                chips.map(k => k.flat).join('') === row.flat && chips.every(k => k.to - k.from === 1)) {
                result.level = level.flat;
                for (const k of chips.slice(1)) {
                    const tag = publicText(k.text, 25, false);
                    if (tag && tag.length <= 24 && !/[:：/?#=]|^LV\d|\d人$/.test(tag) && result.tags.indexOf(tag) < 0) result.tags.push(tag);
                    if (result.tags.length === 12) break;
                }
            } else if (chip.index >= start && date && chip.to === date.from) result.level = level.flat;
        }
        const distributionRegion = dist && (owner(dist, 'member-distribution') || section(dist));
        const distributionEnd = distributionRegion && Math.min(distributionRegion.end, assets && assets.index > dist.index ? assets.index : frame.end);
        if (dist && distributionEnd > dist.end) {
            const stats = [];
            for (const n of below) {
                if (n.index < dist.end || n.end > distributionEnd || n.flat.length > 32) continue;
                const m = /^((?:100|[1-9]?\d)%|\d{2}后|[\u4e00-\u9fff]{2,16})(女生|男生)?共(0|[1-9]\d{0,6})人$/.exec(n.flat);
                if (!m || +m[3] > 1000000 || (result.member_count !== null && +m[3] > result.member_count)) continue;
                const kind = /%$/.test(m[1]) ? 'gender' : /\d后$/.test(m[1]) ? 'age' : 'region';
                if ((kind === 'gender') !== !!m[2] || /^(?:女生|男生|成员|群成员|合计|总计|其他|未知)$/.test(m[1])) continue;
                stats.push({kind: kind, label: m[1], text: (m[2] ? m[2] + ' ' : '') + '共' + m[3] + '人'});
            }
            result.distribution = stats.filter(s => stats.filter(t => s.kind === t.kind).length === 1);
        }
        const assetsRegion = section(assets);
        if (assetsRegion) {
            const options = {'群文件': 'files', '群相册': 'albums', '群精华': 'highlights'};
            for (const n of below) {
                if (!inside(n, assetsRegion) || n.index < assets.end || n.to - n.from !== 1) continue;
                if (!Object.prototype.hasOwnProperty.call(options, n.flat)) break;
                const key = options[n.flat];
                if (result.assets.indexOf(key) < 0) result.assets.push(key);
            }
        }

        function trusted(url, kind) {
            if (!url || url.length > 384) return false;
            if (kind === 'avatar') return url.indexOf('https://p.qlogo.cn/gh/' + number + '/') === 0 &&
                /^https:\/\/p\.qlogo\.cn\/gh\/\d+\/(?:[A-Za-z0-9._~-]{1,96}\/){1,2}$/.test(url);
            const m = /^https:\/\/([a-z0-9.-]+)(\/[A-Za-z0-9._~\/-]+)$/.exec(url);
            if (!m || !/^(?:(?:[a-z0-9-]+\.)+gtimg\.cn|qun\.qq\.com|static-res\.qq\.com|qq-web\.cdn-go\.cn|open\.mobile\.qq\.com)$/.test(m[1])) return false;
            return !/(?:^|[\/_.-])(?:avatars?|heads?|members?|users?|personal|gchatpic|qzone|icons?|logos?|placeholder|default|loading|skeleton)(?=[\/_.-]|$)/i.test(m[2]) &&
                !/\/\.?\.?\//.test(m[2]) && /\.(?:jpe?g|png|webp)$/i.test(m[2]);
        }
        function interactive(n) {
            for (; n && n !== frame; n = n.parent) {
                if (/^(A|BUTTON|NAV)$/.test(n.tag) || /^(button|link)$/.test(attr(n.el, 'role')) ||
                    has(n, 'group-v2__nav-bar') || has(n, 'q-navbar-direction') || has(n, 'avatar-wrapper') || has(n, 'group-description__content')) return true;
            }
            return false;
        }
        function crop(n) {
            const b = n.box, visual = window.visualViewport;
            if (!fits(b, viewport) || !fits(b, n.clip) || n.alpha < 0.999 || !document.elementFromPoint ||
                (visual && (visual.scale !== 1 || visual.offsetLeft || visual.offsetTop || b.right > visual.width || b.bottom > visual.height))) return null;
            // Hit testing alone misses pointer-events:none siblings and small overlays.
            if (decorations.some(r => overlaps(r, b)) || runs.some(r => overlaps(r.box, b)) ||
                elements.some(e => !inside(n, e) && boxOf(e.box) && overlaps(e.box, b))) return null;
            for (let p = n; p; p = p.parent) {
                if ((p.style.filter && p.style.filter !== 'none') || (p.style.transform && p.style.transform !== 'none') ||
                    (p.style.webkitMaskImage && p.style.webkitMaskImage !== 'none')) return null;
                for (const pseudo of ['::before', '::after']) {
                    const s = window.getComputedStyle(p.el, pseudo);
                    if (s.content && s.content !== 'none' && s.content !== 'normal' && s.display !== 'none') return null;
                }
            }
            for (const point of [[0.5, 0.5], [0.1, 0.5], [0.9, 0.5], [0.5, 0.1], [0.5, 0.9]]) {
                if (document.elementFromPoint(b.left + point[0] * b.width, b.top + point[1] * b.height) !== n.el) return null;
            }
            return {x: b.left, y: b.top, width: b.width, height: b.height, viewportWidth: width};
        }
        function picture(n, kind) {
            if (!n || n.kids.length || n.flat || !fits(n.box, n.clip) || attr(n.el, 'aria-busy') === 'true') return;
            if (kind === 'qr' && n.tag === 'CANVAS') {
                if (n.el.width >= 96 && n.el.height >= 96 && Math.abs(n.el.width - n.el.height) <= n.el.width * 0.08) {
                    const rect = crop(n);
                    if (rect) result.qr_rect = rect;
                }
                return;
            }
            let url;
            if (n.tag === 'IMG') {
                const img = n.el;
                if (!img.complete || img.naturalWidth < 32 || img.naturalHeight < 32) return;
                const ratio = img.naturalWidth / img.naturalHeight;
                if (kind === 'cover' ? ratio < 1.25 : ratio < 0.85 || ratio > 1.18) return;
                if (kind === 'qr' && img.naturalWidth < 96) return;
                url = img.currentSrc || img.src;
            } else {
                // CSS has no complete flag. Only a single, empty cover surface is eligible;
                // native must still verify actual non-placeholder pixels after visual commit.
                const bg = n.style.backgroundImage;
                if (document.readyState !== 'complete' || !bg || bg.length > 400 || !/^(cover|100% 100%)$/.test(n.style.backgroundSize)) return;
                const m = /^url\((["']?)(https:\/\/[^()"']+)\1\)$/.exec(bg);
                if (!m) return;
                url = m[2];
            }
            if (!trusted(url, kind)) return;
            result[kind + '_url'] = url;
            const rect = crop(n);
            if (rect) result[kind + '_rect'] = rect;
        }
        const avatar = only(profile.filter(n => n.tag === 'IMG' && has(n, 'avatar') && inside(owner(n, 'avatar-wrapper') || frame, card)));
        if (avatar && !owner(avatar, 'group-description__content') && avatar.box.width >= 32 && avatar.box.height >= 32) picture(avatar, 'avatar');
        const header = owner(title, 'avatar-text-area') || card;
        const covers = content.filter(n => {
            const b = n.box;
            return n.end <= header.index && !interactive(n) && (n.tag === 'IMG' || (n.style.backgroundImage && n.style.backgroundImage !== 'none')) &&
                b.width >= width * 0.72 && b.height >= 72 && b.width >= b.height * 1.25 && b.width <= b.height * 4.5;
        });
        const cover = only(covers);
        if (cover && cover.to === header.from && cover.box.bottom <= header.box.top + 1 && header.box.top - cover.box.bottom <= 80) picture(cover, 'cover');
        const qrLabel = /^(?:QQ)?(?:群|群聊|加群)二维码$/;
        const qr = only(content.filter(n => {
            if (!/^(IMG|CANVAS)$/.test(n.tag) || n === avatar || n === cover || interactive(n) || has(n, 'avatar') || owner(n, 'name-row')) return false;
            const b = n.box;
            if (Math.min(b.width, b.height) < 64 || Math.abs(b.width - b.height) > b.width * 0.08) return false;
            return qrLabel.test(attr(n.el, 'alt').trim()) || qrLabel.test(attr(n.el, 'aria-label').trim()) ||
                (qrLabel.test(n.parent.flat) && n.parent.kids.filter(k => /^(IMG|CANVAS)$/.test(k.tag)).length === 1);
        }));
        picture(qr, 'qr');
        return result;
    } catch (e) {
        return status(e === blocked ? blocked : unavailable, failure);
    }
})()
