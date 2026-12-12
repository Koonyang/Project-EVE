// docs/icon-preview.html 의 런처 심볼을 Android mipmap PNG로 굽는다.
// 사용: node tools/icons/render-launcher.js
const { chromium } = require('playwright');
const path = require('path');
const fs = require('fs');

const root = path.resolve(__dirname, '../..');
const res = path.join(root, 'app/src/main/res');
const densities = { mdpi: 1, hdpi: 1.5, xhdpi: 2, xxhdpi: 3, xxxhdpi: 4 };

(async () => {
  const browser = await chromium.launch();
  const page = await browser.newPage();
  await page.goto('file://' + path.join(root, 'docs/icon-preview.html'));
  // 심볼 정의만 남기고 본문을 비운다.
  await page.evaluate(() => {
    const main = document.querySelector('main');
    for (const el of [...main.children]) if (!el.matches('svg[aria-hidden]')) el.remove();
    main.style.padding = '0';
    document.body.style.background = 'transparent';
    document.body.style.margin = '0';
  });
  const shot = async (html, size, file) => {
    await page.evaluate(([h, s]) => {
      let host = document.getElementById('host');
      if (!host) { host = document.createElement('div'); host.id = 'host'; document.body.appendChild(host); }
      host.innerHTML = h.replaceAll('SIZE', s);
      host.style.cssText = `width:${s}px;height:${s}px;overflow:hidden;`;
    }, [html, size]);
    fs.mkdirSync(path.dirname(file), { recursive: true });
    await (await page.$('#host')).screenshot({ path: file, omitBackground: true });
  };
  const full = (id) => `<svg width="SIZE" height="SIZE" viewBox="0 0 432 432" style="display:block"><use href="#${id}" width="432" height="432"/></svg>`;
  for (const [d, k] of Object.entries(densities)) {
    const dir = path.join(res, `mipmap-${d}`);
    await shot(full('launchFg'), Math.round(108 * k), path.join(dir, 'ic_launcher_foreground.png'));
    await shot(full('launchBg'), Math.round(108 * k), path.join(dir, 'ic_launcher_background.png'));
  }
  await browser.close();
})();
