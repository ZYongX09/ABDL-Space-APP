const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const {resolve} = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

// All text, numbers and URLs are synthetic. Supply only the DOM APIs used by the reader.
const href = 'https://qq-group.invalid/rendered?fixture=one&mode=local';
const scriptPath = resolve(__dirname, '../../main/assets/qq_group_rendered.js');
const source = readFileSync(scriptPath, 'utf8').replace('__EXPECTED_HREF__', () => JSON.stringify(href));
const scripts = [false, true].map(enabled => new vm.Script(source.replace('__QQ_READER_DIAGNOSTICS__', String(enabled)), {filename: scriptPath}));

function box(left, top, width, height) {
    return {left, top, width, height, right: left + width, bottom: top + height};
}

function element(tag, rect, classes = '', children = [], {attrs = {}, style = {}, hidden = false} = {}) {
    const attributes = {class: classes, ...attrs};
    const classNames = new Set(attributes.class.split(/\s+/));
    children.forEach((child, i) => { child.nextSibling = children[i + 1] || null; });
    return {
        nodeType: 1, tagName: tag.toUpperCase(), hidden, firstChild: children[0] || null,
        classList: {contains: name => classNames.has(name)},
        getAttribute: name => attributes[name] ?? null,
        getBoundingClientRect: () => rect,
        computedStyle: {display: tag === 'span' ? 'inline' : 'block', visibility: 'visible',
            opacity: '1', fontSize: '14px', color: 'rgb(0, 0, 0)', overflowX: 'visible', overflowY: 'visible', ...style},
        get innerHTML() { throw new Error('Fixture only allows layout-based text reads'); },
        get textContent() { throw new Error('Fixture only allows layout-based text reads'); },
        get innerText() { throw new Error('Fixture only allows layout-based text reads'); },
    };
}

function label(tag, text, rect, classes = '', options = {}) {
    return element(tag, rect, classes, [{nodeType: 3, data: text, length: text.length, rect: options.textRect ?? rect}], options);
}

const viewport = box(0, 0, 390, 640);
function observe(children, {url = href, topLevel = true, hasBody = true, hit = null, diagnostics = false} = {}) {
    const body = hasBody ? element('body', viewport, '', children) : null;
    const root = element('html', viewport, '', body ? [body] : []);
    root.scrollHeight = viewport.height;
    const context = {
        location: {href: url}, innerWidth: viewport.width, innerHeight: viewport.height, pageYOffset: 0,
        getComputedStyle: node => node.computedStyle,
        document: {
            body, documentElement: root, readyState: 'complete', elementFromPoint: hit,
            createRange() {
                let selected;
                return {selectNodeContents: node => { selected = node; }, getBoundingClientRect: () => selected.rect};
            },
        },
    };
    context.window = context;
    context.top = topLevel ? context : {};
    // Compare host-realm values, just as the WebView caller receives JSON values.
    return JSON.parse(JSON.stringify(scripts[Number(diagnostics)].runInNewContext(context, {timeout: 1000})));
}

const distribution = [
    {kind: 'gender', label: '50%', text: '女生 共12人'},
    {kind: 'region', label: '广东', text: '共7人'},
    {kind: 'age', label: '00后', text: '共11人'},
];
const assetLabels = ['群文件', '群相册', '群精华'];
const full = {
    state: 'ready', name: '合成示例群', group_number: '12345678', member_count: 24, description: '合成简介',
    avatar_url: null, cover_url: null, level: 'LV6', tags: ['科普', '同好'], created_on: '2024-02-29',
    distribution, assets: ['files', 'albums', 'highlights'], qr_url: null,
};

function count(text, {y = 54, classes = 'member-count', ...options} = {}) {
    return label('span', text, box(182, y, 90, 18), classes, options);
}

function group({member = count('24'), intro = full.description, chips = [full.level, ...full.tags],
    date = '2024/02/29', stats = distribution, assets = assetLabels, extra = [], titleOptions,
    title = label('h1', full.name, box(24, 28, 160, 20), 'group-name', titleOptions),
    identityClass = 'detail-info', code = label('span', 'QQ 群号：１２３４５６７８ 复制', box(24, 54, 150, 18), 'normal-code')} = {}) {
    const row = element('div', box(24, 54, 330, 46), identityClass, [
        code,
        ...(member ? [member] : []),
    ]);
    const card = element('section', box(12, 20, 366, 150), 'group-base-info', [
        title, row,
        ...(intro === null ? [] : [label('p', intro, box(24, 101, 310, 18), 'group-description__content')]),
        ...(chips === null ? [] : [element('div', box(24, 125, 330, 18), '', chips.map((chip, i) =>
            label('span', chip, box(24 + i * 62, 125, 56, 18))))]),
        ...(date === null ? [] : [element('div', box(24, 150, 330, 18), '', [
            label('span', '建群时间：', box(24, 150, 85, 18)),
            label('span', date, box(109, 150, 96, 18)),
        ])]),
    ]);
    const children = [card];
    if (stats !== null) children.push(element('section', box(12, 186, 366, 112), 'member-distribution', [
        label('h2', '成员分布', box(24, 191, 130, 18)),
        ...stats.map(({label: heading, text}, i) => {
            const x = 24 + i * 85;
            return element('div', box(x, 216, 80, 42), '', [
                label('span', heading, box(x, 216, 74, 18)), label('span', text, box(x, 237, 80, 18)),
            ]);
        }),
        label('p', '合计共30人', box(24, 275, 120, 18)),
    ]));
    if (assets !== null) children.push(element('section', box(12, 321, 366, 77), '', [
        label('h2', '群资产', box(24, 326, 130, 18)),
        ...assets.map((name, i) => label('a', name, box(24 + i * 90, 350, 80, 18))),
    ]));
    return element('main', viewport, 'group-v2', children.concat(extra));
}

const sample = options => observe([group(options)]);

test('提取身份同行人数、等级标签、建群日期、三栏分布与群资产', () => {
    assert.deepEqual(sample(), full);
});

test('可见的真实零是数值 0；缺失保持 null，不使用分布各栏或合计', () => {
    assert.deepEqual(sample({member: count('０'), stats: null}), {...full, member_count: 0, distribution: []});
    assert.deepEqual(sample({member: null}), {...full, member_count: null});
    assert.deepEqual(sample({member: count('0', {attrs:{'aria-busy':'true'}})}), {...full, member_count: null});
});

test('无专用类名时，只接受与群号同行且明确以“人”为单位的精确人数', () => {
    assert.deepEqual(sample({member: count('24人', {classes: ''})}), full);
    for (const member of [count('24人', {classes: '', y: 77}), count('24', {classes: ''}), count('24/50人')]) {
        assert.deepEqual(sample({member}), {...full, member_count: null});
    }
});

test('有 member-count 类名也不能采纳身份区另一物理行的人数', () => {
    assert.equal(sample({member: count('24人', {y: 77})}).member_count, null);
});

test('隐藏、透明、零面积或完全被裁切的人数均不可采纳', () => {
    for (const [reason, member] of [
        ['hidden', count('24', {hidden: true})],
        ['display:none', count('24', {style: {display: 'none'}})],
        ['opacity:0', count('24', {style: {opacity: '0'}})],
        ['aria-hidden', count('24', {attrs: {'aria-hidden': 'true'}})],
        ['zero-area text range', count('24', {textRect: box(182, 54, 0, 0)})],
        ['overflow clip', element('div', box(182, 54, 90, 18), '', [count('24', {y: 77})], {style: {overflowY: 'hidden'}})],
    ]) assert.deepEqual(sample({member}), {...full, member_count: null}, reason);
});

test('身份标准标题可按原页面排版省略，但完全裁掉的标题不能取', () => {
    const style={overflowX:'hidden',textOverflow:'ellipsis'};
    assert.equal(sample({titleOptions:{style,textRect:box(24,28,199,20)}}).name,full.name);
    assert.deepEqual(sample({titleOptions:{style,textRect:box(185,28,40,20)}}),{state:'loading'});
});

test('非核心字段缺失或无效时只清空对应项', () => {
    for (const [options, expected] of [
        [{intro: null}, {description: null}],
        [{chips: null}, {level: null, tags: []}],
        [{date: null}, {created_on: null}],
        [{date: '2024/02/30'}, {created_on: null}],
        [{stats: [distribution[0], distribution[2]]}, {distribution: [distribution[0], distribution[2]]}],
        [{assets: ['群文件', '群精华']}, {assets: ['files', 'highlights']}],
    ]) assert.deepEqual(sample(options), {...full, ...expected}, JSON.stringify(options));
});

test('群资产整个区块缺失时保留可见且有自身标题的成员分布', () => {
    assert.deepEqual(sample({assets: null}), {...full, assets: []});
});

test('不从原始 HTML 文本、脚本或未渲染内容提取群资料', () => {
    const raw = '<main class="group-v2"><h1 class="group-name">合成假群</h1></main>';
    assert.deepEqual(observe([
        label('pre', raw, box(24, 20, 320, 80)),
        label('script', raw, box(24, 110, 320, 18)),
        element('div', viewport, '', [group()], {hidden: true}),
    ]), {state: 'loading'});
    assert.deepEqual(observe([], {hasBody: false}), {state: 'loading'});
});

test('错误页或验证码出现时停止，不返回底层群资料', () => {
    const blank = element('section', viewport, 'q-blank-page', [
        label('h2', '页面出错了', box(24, 20, 200, 24), 'q-blank-page__title'),
    ]);
    const captcha = element('iframe', box(24, 120, 320, 180), '', [], {attrs: {title: '滑块验证'}});
    assert.deepEqual(observe([group(), blank]), {state: 'unavailable'});
    assert.deepEqual(observe([group(), label('h2', '链接已过期', viewport)]), {state: 'unavailable'});
    assert.deepEqual(observe([group(), captcha]), {state: 'blocked'});
});

test('显式登录遮罩出现时停止，即使底层群资料仍在 DOM 中', () => {
    const login = element('div', viewport, '', [
        label('h2', '请先登录', box(24, 250, 180, 24)),
        element('input', box(24, 282, 220, 26), '', [], {attrs: {type: 'password', autocomplete: 'current-password'}}),
    ], {attrs: {role: 'dialog'}});
    const result = observe([group(), login]);
    assert.equal(result.state, 'blocked');
    assert.deepEqual(result, {state: 'blocked'});
});

test('常见短写日期规范化且不会采纳孤立的群资产文字', () => {
    assert.equal(sample({date:'2024/2/9'}).created_on, '2024-02-09');
    assert.equal(sample({date:'1998/2/9'}).created_on, null);
    assert.equal(sample({date:'2024/2-9'}).created_on, null);
    const ungrouped = [label('h2', '群资产', box(24, 420, 130, 18)),
        label('a', '群文件', box(24, 449, 80, 18))];
    assert.deepEqual(sample({assets:null, extra:ungrouped}).assets, []);
});

test('只给已显示的、明确标记的二维码候选返回取图矩形', () => {
    const area = box(260, 464, 96, 96);
    const qr = Object.assign(element('canvas', area, '', [], {attrs:{'aria-label':'群二维码'}}), {width:192, height:192});
    const tree = group({extra:[qr]});
    const observed = observe([tree], {hit:()=>qr});
    assert.deepEqual(observed.qr_rect,{x:260,y:464,width:96,height:96,viewportWidth:390});
    assert.equal(observed.qr_url,null);
    assert.equal(observe([tree], {hit:()=>null}).qr_rect,undefined);
    const unlabeled = Object.assign(element('canvas',area), {width:192,height:192});
    assert.equal(observe([group({extra:[unlabeled]})], {hit:()=>unlabeled}).qr_rect,undefined);
});

test('简短登录提示和可见但不在无障碍树里的验证框也停止读取', () => {
    const title = label('h2', '请先登录QQ后继续', box(24, 250, 180, 24));
    const challenge = element('iframe', box(24, 250, 320, 160), '', [],
        {attrs:{title:'滑块验证', 'aria-hidden':'true'}});
    for (const obstacle of [title, challenge]) assert.deepEqual(observe([group(), obstacle]), {state:'blocked'});
});

test('诊断区分资料区未出现、群号未读到与群号格式拒绝，不返回原文', () => {
    const options = {diagnostics: true};
    assert.deepEqual(observe([], options), {state: 'loading', diagnostic: 'group_frame_missing'});
    const absent = label('span', '', box(24, 54, 150, 18), 'normal-code');
    assert.deepEqual(observe([group({code: absent})], options), {state: 'loading', diagnostic: 'number_missing'});
    const broken = label('span', '群号：1234 5678', box(24, 54, 150, 18), 'normal-code');
    assert.deepEqual(observe([group({code: broken})], options), {state: 'unavailable', diagnostic: 'number_format'});
    assert.deepEqual(observe([group()], options), full);
});

test('诊断说明页面验证或预算限制，不返回该节点的文案或属性', () => {
    const options = {diagnostics: true};
    const iframe = element('iframe', box(20, 180, 320, 120), '', [], {attrs: {title: '滑块验证'}});
    const longAlt = element('img', box(24, 480, 50, 50), '', [], {attrs: {alt: 'private'.repeat(90)}});
    assert.deepEqual(observe([group(), iframe], options), {state: 'blocked', diagnostic: 'verification_control'});
    assert.deepEqual(observe([group(), longAlt], options), full);
    assert.deepEqual(observe([group()], {...options, url: href + '#other'}), {state: 'location_changed', diagnostic: 'document_mismatch'});
    assert.deepEqual(observe([group(), longAlt]), full);
    const challenge = element('img', viewport, 'x'.repeat(600), [], {attrs: {alt: 'x'.repeat(600) + '验证码'}});
    assert.deepEqual(observe([group(), challenge]), {state: 'blocked'});
    const tooLong = element('iframe', viewport, '', [], {attrs: {title: 'x'.repeat(9000)}});
    assert.deepEqual(observe([group(), tooLong], options), {state: 'unavailable', diagnostic: 'attribute_limit'});
});

const numberLabel = (value, cls = 'normal-code') => label('span', value, box(24, 54, 150, 18), cls);

test('群号或标题占位、重建中双卡等到唯一可读，开关诊断不改变决策', () => {
    const card = group().firstChild;
    const doubleCard = element('main', viewport, 'group-v2', [card, group().firstChild]);
    const doubleCode = element('div', viewport, '', [numberLabel('12345678'), numberLabel('87654321')]);
    for (const [children, reason] of [
        [[group({code: numberLabel('群号：加载中…')})], 'number_pending'],
        [[group({code: numberLabel('群号：--')})], 'number_pending'],
        [[group({code: numberLabel('群号：123')})], 'number_pending'],
        [[group({code: numberLabel('群号：0')})], 'number_pending'],
        [[element('main', viewport, 'group-v2', [group().firstChild], {attrs:{'aria-busy':'true'}})], 'group_card_pending'],
        [[group({identityClass:'renamed',code:numberLabel('12345678')})], 'identity_scope'],
        [[group({code: numberLabel('群号：')})], 'number_pending'],
        [[group({title: label('h1', '正在加载...', box(24, 28, 160, 20), 'group-name')})], 'name_pending'],
        [[group({titleOptions: {attrs: {'aria-busy': 'true'}}})], 'name_pending'],
        [[group(), group()], 'group_frame_ambiguous'], [[doubleCard], 'group_card_ambiguous'],
        [[group({code: doubleCode})], 'identity_ambiguous'],
    ]) {
        assert.deepEqual(observe(children), {state: 'loading'});
        assert.deepEqual(observe(children, {diagnostics:true}), {state: 'loading', diagnostic: reason});
    }
    assert.deepEqual(sample(), full);
});

test('保留同一卡片身份锚点，允许无冒号、靓号和改名的身份行，不从简介、分布和普通数字取群号', () => {
    for (const code of [numberLabel('群号 12345678'), numberLabel('QQ群号：１２３４５６７８复制群号', 'lianghao-code')]) {
        assert.deepEqual(sample({code, identityClass: 'group-subtitle'}), full);
    }
    assert.deepEqual(sample({identityClass: 'group-subtitle', member: null}), {...full, member_count: null});
    assert.deepEqual(sample({code: numberLabel('群号：12345678', 'new-code')}), full);
    for (const options of [
        {identityClass: 'member-distribution'}, {identityClass: 'group-description__content'},
        {identityClass: 'group-subtitle', code: numberLabel('12345678')},
        {code: numberLabel('12345678', 'new-code')}, {code: numberLabel('群号：12345678', 'member-count')},
        {code: numberLabel('群号：12345678', 'group-description__content')},
    ]) assert.notEqual(sample(options).state, 'ready');
    assert.equal(sample({code: numberLabel('群号：87654321')}).group_number, '87654321');
});

test('群名类改名后只取同一资料行唯一可见标题，不把操作、正文或徽章当群名', () => {
    function renamed(heading, extra = [], rowOptions = {}, wrapper = 'text-info') {
        const name = element('div', box(24,28,210,20), 'name-row', [heading, ...extra], rowOptions);
        const row = element('div', box(24,54,310,18), 'detail-info', [numberLabel('群号：12345678'), count('24人')]);
        const text = element('div', viewport, wrapper, [name, row]);
        const card = element('section', viewport, 'group-base-info', [text]);
        return observe([element('main', viewport, 'group-v2', [card])]);
    }
    const heading = () => label('h2', full.name, box(24,28,160,20), 'renamed');
    const result = renamed(heading());
    assert.equal(result.name, full.name);
    assert.equal(result.group_number, full.group_number);
    assert.equal(result.member_count, 24);
    for (const value of [renamed(label('p', '简介', box(24,28,160,20))),
        renamed(heading(), [heading()]), renamed(heading(), [label('span', 'LV4', box(185,28,30,20))]),
        renamed(heading(), [], {hidden:true}), renamed(heading(), [], {attrs:{'aria-busy':'true'}}),
        renamed(heading(), [], {}, 'other'), renamed(heading(), [], {attrs:{role:'button'}}),
        renamed(element('h2', viewport, '', [label('a','申请加群',box(24,28,160,20))]))]) {
        assert.notEqual(value.state, 'ready');
        assert.equal(value.name, undefined);
    }
});

test('只拼接同排正序、间距连续的横向数字片段，人数遵守同样规则', () => {
    function parts(cls, x, first, last, dx = 0, dy = 0) {
        const options = {style: {display:'block'}};
        return element('span', box(x, 54, 85, 18), cls, [
            label('span', first, box(x, 54, 30, 18), '', options),
            label('span', last, box(x + 30 + dx, 54 + dy, 30, 18), '', options),
        ], {style: {display:'inline-flex'}});
    }
    const code = parts('normal-code', 24, '１２３４', '5678');
    assert.deepEqual(sample({code, member: parts('member-count', 182, '2', '4人')}), full);
    for (const [dx,dy] of [[40,0], [-62,0], [0,19]]) {
        assert.notEqual(sample({code: parts('normal-code', 70, '1234', '5678', dx, dy)}).state, 'ready');
        assert.equal(sample({member: parts('member-count', 182, '2', '4人', dx, dy)}).member_count, null);
    }
    for (const s of ['群号：1234 5678', '1234\n5678', '12345678 / 24人', '12345678-87654321', '群号：01234567'])
        assert.notEqual(sample({code:numberLabel(s)}).state, 'ready');
});

test('没有布局盒的外层不裁剪后代，实际隐藏、溢出裁切和不可见数字仍不能取', () => {
    function wrapped(style) {
        return element('div', box(24, 54, 0, 0), '', [numberLabel('群号：12345678')], {style});
    }
    assert.deepEqual(sample({code: wrapped({display:'contents', overflowX:'hidden', overflowY:'hidden'})}), full);
    assert.deepEqual(sample({code: wrapped({overflowX:'visible'})}), full);
    assert.deepEqual(sample({code: wrapped({visibility:'hidden'})}), full);
    assert.notEqual(sample({code: wrapped({overflowX:'hidden'})}).state, 'ready');
    assert.notEqual(sample({code: wrapped({opacity:'0'})}).state, 'ready');
    const clipped = label('span', '12345678', box(24, 54, 36, 18), 'normal-code',
        {style:{overflowX:'hidden', textOverflow:'ellipsis'}, textRect:box(24, 54, 96, 18)});
    assert.notEqual(sample({code: clipped}).state, 'ready');
});

test('嵌套单行标题省略可识别，完全裁掉或竖向仅露出边缘的标题不可取', () => {
    const title = (rect) => element('h1', box(24, 28, 160, 20), 'group-name', [
        label('span', full.name, box(24, 28, 66, 20), '', {style:{overflowX:'hidden', overflowY:'hidden', textOverflow:'ellipsis'}, textRect:rect}),
    ]);
    assert.deepEqual(sample({title:title(box(24, 28, 180, 20))}), full);
    assert.deepEqual(sample({title:title(box(23.75, 27.5, 180, 21))}), full);
    for (const rect of [box(100,28,120,20),box(24,47,180,20)]) assert.notEqual(sample({title:title(rect)}).state, 'ready');
});

test('注释及普通装饰属性不挤占资料预算，仍扫描后面的验证提示并有硬上限', () => {
    const comments = n => Array.from({length:n}, () => ({nodeType:8}));
    const decoration = element('div', viewport, 'x'.repeat(800), comments(1200));
    assert.deepEqual(observe([group(), decoration]), full);
    assert.deepEqual(observe([group(), decoration, label('h2', '请先登录', viewport)]), {state:'blocked'});
    const tooMany = element('div', viewport, '', comments(9000));
    assert.deepEqual(observe([group(), tooMany], {diagnostics:true}), {state:'unavailable', diagnostic:'node_limit'});
});

test('只接受顶层网页，地址改变时不返回任何资料或链接', () => {
    for (const options of [{topLevel: false}, {url: href.replace('qq-group.invalid', 'other.invalid')},
        {url: href.replace('/rendered', '/login')}]) {
        assert.deepEqual(observe([group()], options), {state: 'unavailable'});
    }
    for (const url of [href + '#fragment', href.replace('fixture=one&mode=local', 'mode=local&fixture=one'),
        href.replace('fixture=one', 'fixture=two'), href.split('?')[0]]) {
        assert.deepEqual(observe([group()], {url}), {state: 'location_changed'});
        assert.deepEqual(observe([group()], {url, diagnostics:true}), {state: 'location_changed', diagnostic: 'document_mismatch'});
    }
});
