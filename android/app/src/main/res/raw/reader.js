function reader(size, dark) {
    const root = document.scrollingElement;
    if (!root || !document.body) return;

    // Follow the text at the center of the screen across line wrapping. At the
    // ends, or if that text disappears, preserve the fraction scrolled instead.
    const extent = () => Math.max(0, root.scrollHeight - root.clientHeight);
    const before = extent();
    const progress = before === 0 ? 0 : before - root.scrollTop <= 2 ? 1 : root.scrollTop / before;
    const caret = progress > 0 && progress < 1 &&
        document.caretRangeFromPoint(innerWidth / 2, innerHeight / 2);
    const anchor = caret && caret.startContainer.nodeType === Node.TEXT_NODE && caret.getBoundingClientRect();

    const key = Symbol.for("cofold.reader");
    if (document[key]) document[key]();
    if (size) {
        const ink = dark ? "#f2f1fa" : "#1c1c28";
        const paper = dark ? "#252532" : "#fff";
        const link = dark ? "#bfb1ff" : "#5943c5";
        const css = `
            html, html body {
                background: ${paper} !important; color: ${ink} !important;
                color-scheme: ${dark ? "dark" : "light"} !important;
            }
            html body {
                box-sizing: border-box !important; max-width: 760px !important;
                margin: 0 auto !important; padding: 24px !important;
                overflow-wrap: anywhere !important;
            }
            body, body p, body li, body blockquote {
                font: ${size}px/1.95 Georgia, "Noto Serif CJK SC", serif !important;
            }
            body h1 { font-size: ${size + 8}px !important; line-height: 1.45 !important; }
            body div, body main, body article, body section, body header, body p, body li,
            body h1, body h2, body h3, body blockquote, body span {
                background: transparent !important; color: inherit !important;
            }
            body a { color: ${link} !important; }
            body nav, body aside, body > footer, body > header, body [role=navigation] {
                display: none !important;
            }
            body img, body video, body iframe { max-width: 100% !important; }
            /* Only trim the masthead and cover when a separate article body contains the title and prose. */
            body article:has(> :is(div, section) h1):has(> :is(div, section) p)
                > :is(header, div, button):not(:has(h1, p, input, form, figure)):has(~ :is(div, section) h1) {
                display: none !important;
            }
            body article > :is(div, section):has(h1):has(p) {
                padding: 0 !important;
            }
        `;

        // Constructed sheets also work on sites that block inline styles.
        let remove;
        if ("adoptedStyleSheets" in document && CSSStyleSheet.prototype.replaceSync) {
            const sheet = new CSSStyleSheet();
            sheet.replaceSync(css);
            document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
            remove = () => {
                document.adoptedStyleSheets = document.adoptedStyleSheets.filter(item => item !== sheet);
            };
        } else {
            const style = document.createElement("style");
            style.textContent = css;
            document.head.appendChild(style);
            remove = () => style.remove();
        }
        const clear = () => {
            remove();
            delete document[key];
            window.removeEventListener("pagehide", clear);
        };
        document[key] = clear;
        window.addEventListener("pagehide", clear);
    }

    const after = anchor && anchor.height && caret.getBoundingClientRect();
    const y = after && after.height ? root.scrollTop + after.top - anchor.top : progress * extent();
    window.scrollTo({top: y, behavior: "instant"});
}
