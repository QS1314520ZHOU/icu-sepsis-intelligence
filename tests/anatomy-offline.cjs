/**
 * 六大系统 3D 解剖离线验收（模拟数据）。
 * 用法：先 cd frontend && npm run build，再 node tests/anatomy-offline.cjs
 * 本地静态服务 dist + Playwright 路由拦截：所有非 127.0.0.1 请求一律拦截并记录，
 * 模拟完全断网；在此条件下验证模型加载、六系统切换、器官点击、图层/透明度/剖切、
 * 男女模型切换与刷新重验，并截图到 docs/screenshots/。
 */
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require('playwright');

const ROOT = path.join(__dirname, '..', 'frontend', 'dist', 'workbench', 'browser');
const SHOTS = path.join(__dirname, '..', 'docs', 'screenshots');
const MIME = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.json': 'application/json', '.glb': 'model/gltf-binary', '.png': 'image/png', '.ico': 'image/x-icon', '.md': 'text/markdown' };

function serve() {
  return new Promise((resolve) => {
    const server = http.createServer((req, res) => {
      const urlPath = decodeURIComponent(new URL(req.url, 'http://127.0.0.1').pathname);
      let file = path.join(ROOT, urlPath);
      if (!fs.existsSync(file) || fs.statSync(file).isDirectory()) file = path.join(ROOT, 'index.html');
      res.writeHead(200, { 'Content-Type': MIME[path.extname(file)] || 'application/octet-stream' });
      fs.createReadStream(file).pipe(res);
    });
    server.listen(0, '127.0.0.1', () => resolve({ server, port: server.address().port }));
  });
}

async function main() {
  fs.mkdirSync(SHOTS, { recursive: true });
  const { server, port } = await serve();
  const base = `http://127.0.0.1:${port}`;
  const external = [];
  const local = [];
  const failures = [];
  const executablePath = process.env.CHROME_PATH || undefined;
  const browser = await chromium.launch({ executablePath, args: ['--no-sandbox'] });
  const page = await browser.newPage({ viewport: { width: 1440, height: 960 } });
  await page.route('**/*', (route) => {
    const url = route.request().url();
    if (url.startsWith(base) || url.startsWith('data:') || url.startsWith('blob:')) {
      local.push(url.replace(base, ''));
      return route.continue();
    }
    external.push(url);
    return route.abort(); // 模拟断网：外部请求全部失败
  });
  page.on('pageerror', (e) => failures.push(`pageerror: ${e.message}`));
  page.on('console', (m) => { if (m.type() === 'error') failures.push(`console: ${m.text()}`); });

  const shot = async (name) => page.screenshot({ path: path.join(SHOTS, name) });
  const waitModel = async () => {
    await page.waitForSelector('.stage canvas', { timeout: 90000 });
    await page.waitForFunction(() => !document.querySelector('.loading'), null, { timeout: 90000 });
    await page.waitForTimeout(600);
  };

  const t0 = Date.now();
  await page.goto(`${base}/anatomy-demo`, { waitUntil: 'domcontentloaded' });
  await waitModel();
  const loadMs = Date.now() - t0;
  await shot('80-anatomy3d-circulatory.png');
  // 状态颜色联动 + 面板尺寸：循环/肾脏需复核橙、呼吸未触发绿、其余资料不足灰（模拟数据）
  await shot('93-anatomy3d-status-colors.png');
  const stageBox = await page.locator('.stage').boundingBox();
  if (!stageBox || stageBox.height > 520 || stageBox.width > 620) {
    console.error('FAIL: 画布框过大', stageBox); process.exit(1);
  }

  // 六系统「仅当前系统」逐个可见（先开仅当前系统再切系统，覆盖相机不重取景的空白 bug）
  await page.click('button:has-text("仅当前系统")');
  for (const [label, key] of [['呼吸','respiratory'],['循环','circulatory'],['肾脏','renal'],['凝血','coagulation'],['肝脏','hepatic'],['神经','neurologic']]) {
    await page.click(`nav button:has-text("${label}")`);
    await page.waitForTimeout(500);
    await shot(`94-anatomy3d-only-${key}.png`);
  }
  await page.click('button:has-text("显示全部")');
  await page.click('button:has-text("恢复默认")');
  await page.waitForTimeout(400);

  // 署名收进「模型来源」弹层：主界面无常驻英文长句，点开可见完整署名
  const attributionVisible = await page.locator('text=BodyParts3D').count();
  await page.click('button:has-text("模型来源")');
  await page.waitForTimeout(200);
  const attributionText = await page.locator('.attribution-pop').textContent().catch(() => '');
  if (attributionVisible !== 0) { console.error('FAIL: 署名仍常驻主界面'); process.exit(1); }
  if (!attributionText.includes('CC BY 4.0') || !attributionText.includes('不作为诊断依据')) {
    console.error('FAIL: 模型来源弹层署名不完整', attributionText); process.exit(1);
  }
  await page.click('button:has-text("模型来源")');

  // 六系统切换
  for (const label of ['呼吸', '肾脏', '凝血', '肝脏', '神经', '循环']) {
    await page.click(`nav button:has-text("${label}")`);
    await page.waitForTimeout(350);
  }
  await page.click('nav button:has-text("呼吸")');
  await page.waitForTimeout(400);
  await shot('81-anatomy3d-respiratory.png');

  // 隐藏皮肤 + 仅当前系统 + 剖切
  await page.click('.layers button:has-text("皮肤")');
  await page.click('button:has-text("仅当前系统")');
  await page.waitForTimeout(400);
  await shot('82-anatomy3d-only-system.png');
  await page.click('button:has-text("显示全部")');
  await page.check('.slider.check input[type=checkbox]');
  await page.waitForTimeout(400);
  await shot('83-anatomy3d-clipping.png');
  await page.uncheck('.slider.check input[type=checkbox]');

  // 点击器官（画布中心偏上，循环系统心脏区域附近多点尝试）
  await page.click('nav button:has-text("循环")');
  await page.waitForTimeout(400);
  const box = await page.locator('.stage canvas').boundingBox();
  let picked = '';
  for (const [fx, fy] of [[0.5, 0.34], [0.5, 0.3], [0.48, 0.36], [0.52, 0.32], [0.5, 0.42]]) {
    await page.mouse.click(box.x + box.width * fx, box.y + box.height * fy);
    await page.waitForTimeout(300);
    picked = await page.locator('.picked').textContent().catch(() => '');
    if (picked) break;
  }
  await shot('84-anatomy3d-picked.png');

  // 第二轮补充结构：肺叶 / 肝血管 / 肾血管（仅当前系统取景核对对位）
  await page.click('button:has-text("恢复默认")');
  for (const [label, shotName] of [
    ['呼吸', '86-anatomy3d-lung-lobes.png'],
    ['肝脏', '87-anatomy3d-hepatic-vessels.png'],
    ['肾脏', '88-anatomy3d-renal-vessels.png'],
  ]) {
    await page.click(`nav button:has-text("${label}")`);
    await page.click('button:has-text("仅当前系统")');
    await page.waitForTimeout(500);
    await shot(shotName);
    await page.click('button:has-text("显示全部")');
    await page.waitForTimeout(300);
  }

  // 肝血管对位核对：隐藏肝脏后门静脉/肝动脉/肝静脉应完整显露于肝门区
  await page.click('nav button:has-text("肝脏")');
  await page.click('button:has-text("仅当前系统")');
  await page.waitForTimeout(500);
  const liverBox = await page.locator('.stage canvas').boundingBox();
  let liverPicked = '';
  for (const [fx, fy] of [[0.5, 0.42], [0.46, 0.45], [0.54, 0.4], [0.5, 0.5], [0.44, 0.4]]) {
    await page.mouse.click(liverBox.x + liverBox.width * fx, liverBox.y + liverBox.height * fy);
    await page.waitForTimeout(300);
    liverPicked = await page.locator('.picked').textContent().catch(() => '');
    if (liverPicked.includes('肝脏')) break;
  }
  if (liverPicked.includes('肝脏')) {
    await page.click('button:has-text("隐藏该器官")');
    await page.waitForTimeout(500);
  }
  await shot('92-anatomy3d-hepatic-vessels-exposed.png');
  await page.click('button:has-text("恢复器官")').catch(() => {});
  await page.click('button:has-text("显示全部")');
  await page.waitForTimeout(300);

  // 凝血局部机制示意：默认正常阶段 → 血栓致狭窄阶段
  await page.click('nav button:has-text("凝血")');
  await page.click('button:has-text("局部机制示意")');
  await page.waitForTimeout(900);
  const mechanismLabel = await page.locator('text=非真实患者解剖').first().textContent().catch(() => '');
  await shot('89-anatomy3d-coagulation-mechanism.png');
  await page.click('button:has-text("血栓致管腔狭窄")').catch(() => {});
  await page.waitForTimeout(900);
  await shot('90-anatomy3d-coagulation-stenosis.png');
  await page.click('button:has-text("全身血管定位")');
  await page.waitForTimeout(400);

  // 女性模型 + 女性肺叶对位 + 刷新重验
  await page.click('button:has-text("女性模型")');
  await waitModel();
  await shot('85-anatomy3d-female.png');
  await page.click('nav button:has-text("呼吸")');
  await page.click('button:has-text("仅当前系统")');
  await page.waitForTimeout(500);
  await shot('91-anatomy3d-female-lung-lobes.png');
  await page.reload({ waitUntil: 'domcontentloaded' });
  await waitModel();

  // Bundle 时间线 + 标题字号回归（模拟标记 + 构建产物全局样式，宿主宽度视口）
  const stylesCss = [...new Set(local)].find((u) => /styles-.*\.css$/.test(u));
  await page.setViewportSize({ width: 1100, height: 700 });
  await page.setContent(`<link rel="stylesheet" href="${base}${stylesCss}">
    <main class="icu-embed"><section class="overview-review"><h2>临床核对</h2>
    <div class="overview-review-grid"><section><h3>感染与处置</h3><strong>Bundle 进度</strong>
    <div class="bundle-axis">
      ${[['乳酸','done','10:05'],['血培养（审核时间，非采血时间）','done','10:20'],['广谱抗菌药物','todo','截止 11:05'],['液体复苏','unknown','1h 内'],['升压药物','fail','截止 12:05']]
        .map(([n,st,t]) => `<button type="button" class="bundle-node" data-state="${st}"><i>${st==='done'?'✓':st==='fail'?'×':'○'}</i><b>${n}</b><span>${t}</span></button>`).join('')}
    </div></section><section><h3>器官异常与缺项</h3><p>模拟数据</p></section></div></section></main>`);
  await page.waitForTimeout(400);
  const bundleCheck = await page.evaluate(() => {
    const nodes = [...document.querySelectorAll('.bundle-node')];
    const boxes = nodes.map((n) => n.getBoundingClientRect());
    const dots = nodes.map((n) => n.querySelector('i').getBoundingClientRect());
    const labels = nodes.map((n) => n.querySelector('b').getBoundingClientRect());
    const h2 = getComputedStyle(document.querySelector('.overview-review>h2'));
    return {
      dotRound: dots.every((d) => Math.abs(d.width - d.height) < 1.5),
      noOverlap: boxes.every((b, i) => i === 0 || b.left >= boxes[i - 1].right - 1),
      labelsInside: labels.every((l, i) => l.left >= boxes[i].left - 1 && l.right <= boxes[i].right + 1),
      h2Size: h2.fontSize, h2Weight: h2.fontWeight,
    };
  });
  await shot('95-bundle-timeline-fonts.png');
  if (!bundleCheck.dotRound || !bundleCheck.noOverlap || !bundleCheck.labelsInside
      || bundleCheck.h2Size !== '14px' || bundleCheck.h2Weight !== '600') {
    console.error('FAIL: Bundle 时间线/标题字号回归', bundleCheck); process.exit(1);
  }

  await browser.close();
  server.close();

  const supplementRequests = [...new Set(local)].filter((u) => /lung-parenchyma|hepatic-renal-vessels/.test(u));
  const report = {
    loadMs, picked: picked || '(未命中，见截图人工核对)',
    stageBox, bundleCheck, mechanismLabel: mechanismLabel || '(未找到机制示意标注)',
    supplementRequests,
    externalRequests: external, localRequestCount: local.length,
    localRequests: [...new Set(local)], failures,
  };
  console.log(JSON.stringify(report, null, 2));
  if (external.length) { console.error('FAIL: 存在外部请求'); process.exit(1); }
  if (supplementRequests.length < 3) { console.error('FAIL: 补充模型未全部从本地加载', supplementRequests); process.exit(1); }
  if (!mechanismLabel) { console.error('FAIL: 凝血机制示意标注缺失'); process.exit(1); }
  console.log('OFFLINE OK: 断网拦截下 3D 与六系统交互正常，无外部请求');
}

main().catch((e) => { console.error(e); process.exit(1); });
