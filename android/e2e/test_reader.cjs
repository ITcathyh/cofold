// Run with Node and playwright-core on NODE_PATH, and Chrome installed.
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const { chromium } = require("playwright-core");

const script = fs.readFileSync(path.join(__dirname, "../app/src/main/res/raw/reader.js"), "utf8");

async function testReader(browser, legacy) {
    const page = await browser.newPage({ viewport: { width: 390, height: 720 } });
    const apply = (size, dark = false) => page.evaluate(`(${script})(${size}, ${dark})`);
    const paragraphs = Array.from({ length: 50 }, (_, i) =>
        `<p id="p${i}">${("Some long article text from paragraph " + i + ". ").repeat(7)}</p>`);
    const policy = legacy ? "" : "<meta http-equiv='Content-Security-Policy' content=\"style-src 'none'\">";
    await page.setContent(`<!doctype html>${policy}<nav>Links</nav>
        <main><article><header><h1>Article</h1></header>${paragraphs.join("")}</article>
        <input><button onclick="this.textContent='clicked'">Click</button></main>`);
    await page.evaluate(legacy => {
        if (legacy) {
            delete Document.prototype.adoptedStyleSheets;
        } else {
            window.siteSheet = new CSSStyleSheet();
            document.adoptedStyleSheets = [window.siteSheet];
        }
        document.querySelector("input").value = "pending edit";
        window.article = document.querySelector("article");
        document.querySelector("#p23").scrollIntoView({ block: "center" });
    }, legacy);

    const center = () => page.evaluate(() => document.elementFromPoint(innerWidth / 2, innerHeight / 2).id);
    const original = await page.content();
    assert.equal(await center(), "p23");
    await apply(19);
    assert.equal(await page.locator("nav").isVisible(), false);
    assert.equal(await page.locator("h1").isVisible(), true);
    assert.equal(await center(), "p23");
    await apply(27, true);
    assert.equal(await center(), "p23");
    assert.equal(await page.locator("#p23").evaluate(p => getComputedStyle(p).fontSize), "27px");
    assert.equal(await page.locator("body").evaluate(b => getComputedStyle(b).backgroundColor), "rgb(37, 37, 50)");
    await apply(0);
    assert.equal(await center(), "p23");
    assert.equal(await page.content(), original);
    assert.equal(await page.evaluate(() => window.article === document.querySelector("article")), true);
    assert.equal(await page.locator("nav").isVisible(), true);

    await page.evaluate(() => scrollTo(0, document.documentElement.scrollHeight));
    for (const size of [19, 21, 15, 0]) {
        await apply(size);
        const gap = await page.evaluate(() => document.scrollingElement.scrollHeight - scrollY - innerHeight);
        assert.ok(Math.abs(gap) <= 1, `Font size ${size} left ${gap}px unread`);
    }
    assert.equal(await page.locator("input").inputValue(), "pending edit");
    await page.locator("button").click();
    assert.equal(await page.locator("button").textContent(), "clicked");
    await apply(19);
    await page.evaluate(() => window.dispatchEvent(new PageTransitionEvent("pagehide", { persisted: true })));
    assert.equal(await page.locator("nav").isVisible(), true);
    if (!legacy) {
        assert.equal(await page.evaluate(() => document.adoptedStyleSheets.length), 1);
        assert.equal(await page.evaluate(() => document.adoptedStyleSheets[0] === window.siteSheet), true);
    }
    await page.setContent(`<!doctype html><article><div id="mast">Brand</div>
        <button id="hero"><img alt="Cover"></button>
        <div style="padding: 32px"><h1>Article</h1><p>First paragraph</p>
        <figure>Illustration</figure><p>Second paragraph</p></div></article>`);
    await apply(19);
    assert.equal(await page.locator("#mast").isVisible(), false);
    assert.equal(await page.locator("#hero").isVisible(), false);
    assert.equal(await page.locator("h1").isVisible(), true);
    assert.equal(await page.locator("figure").isVisible(), true);
    await apply(0);
    assert.equal(await page.locator("#hero").isVisible(), true);
    assert.equal(await page.locator("#mast").isVisible(), true);
    await page.close();
}

(async () => {
    const browser = await chromium.launch({ channel: "chrome" });
    try {
        await testReader(browser, false);
        await testReader(browser, true);
    } finally {
        await browser.close();
    }
})();
