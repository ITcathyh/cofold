import Foundation

/// A paragraph shared by the original page and Reader. The DOM path is used only across translations of the
/// same document, while the words let Reader and a later visit find the paragraph in their own document.
public struct ReadingPosition: Codable, Equatable, Sendable {
    public var paragraph: String?
    public var blockID: String?
    public var path: [Int]?
    public var progress: Double
    public var quote: String?
    public var page: Int?

    public var hasPosition: Bool { paragraph != nil || blockID != nil || path != nil || page != nil || progress > 0 }

    public static func read(_ json: String?) -> Self? {
        json.flatMap { try? JSONDecoder().decode(Self.self, from: Data($0.utf8)) }
    }

    public static func samePage(_ first: String, _ second: String) -> Bool {
        func address(_ value: String) -> URLComponents? {
            guard var parts = URLComponents(string: value), parts.scheme != nil else { return nil }
            parts.fragment = parts.fragment?.components(separatedBy: ":~:").first
            if parts.fragment?.isEmpty == true { parts.fragment = nil }
            return parts
        }
        guard let first = address(first), let second = address(second) else { return false }
        return first == second
    }

    public static let captureScript = #"""
    (() => {
      const selection = getSelection();
      const range = selection?.rangeCount ? selection.getRangeAt(0) : null;
      const start = range?.startContainer;
      const end = range?.endContainer;
      const element = node => node?.nodeType === Node.ELEMENT_NODE ? node : node?.parentElement;
      const editable = node => element(node)?.closest('input, textarea, select, [contenteditable]:not([contenteditable=false])');
      const quote = range && !range.collapsed && !editable(start) && !editable(end)
        && !editable(document.activeElement) ? selection.toString().trim() : '';
      const selector = 'p,li,h1,h2,h3,h4,h5,h6,blockquote,pre,td,figcaption,[data-page-number]';
      const candidates = document.querySelectorAll(selector);
      const x = Math.min(innerWidth / 2, Math.max(0, (document.body?.getBoundingClientRect().right ?? innerWidth) - 2));
      const top = Math.min(100, innerHeight / 4);
      const atTop = document.elementFromPoint(x, top);
      let block = (quote ? element(start) : atTop)?.closest(selector);
      if (!block && !quote) {
        block = Array.from(candidates).find(el => {
          const r = el.getBoundingClientRect();
          return r.height > 0 && r.bottom > top && r.top < innerHeight;
        });
      }
      const text = (block?.innerText ?? '').trim().replace(/\s+/g, ' ').slice(0, 400);
      const path = [];
      for (let node = block; node && node !== document.body; node = node.parentElement) {
        if (!node.parentElement) break;
        path.unshift(Array.prototype.indexOf.call(node.parentElement.children, node));
      }
      const documentScroll = document.scrollingElement;
      const height = Math.max(1, (documentScroll?.scrollHeight ?? 0) - innerHeight);
      const mime = document.contentType;
      const pdfPage = element(start)?.closest('[data-page-number]');
      const page = mime === 'application/pdf'
        ? Number(pdfPage?.dataset.pageNumber || new URLSearchParams(location.hash.slice(1)).get('page'))
        : 0;
      return JSON.stringify({
        paragraph: text || null, blockID: block?.id || null, path: path.length ? path : null,
        progress: Math.min(1, Math.max(0, (documentScroll?.scrollTop ?? 0) / height)),
        quote: quote.slice(0, 2000) || null, page: Number.isSafeInteger(page) && page > 0 ? page : null
      });
    })()
    """#

    /// Returns "quote", "paragraph", "page", "progress" or "missing". Only a real text match restores a selection.
    public func restoreScript(sameDocument: Bool, allowProgress: Bool) -> String {
        guard let data = try? JSONEncoder().encode(self), let position = String(data: data, encoding: .utf8) else { return "'missing'" }
        return #"""
        ((anchor) => {
          const normalize = text => text.trim().replace(/\s+/g, ' ');
          const selector = 'p,li,h1,h2,h3,h4,h5,h6,blockquote,pre,td,figcaption,[data-page-number]';
          const visible = el => {
            const r = el.getBoundingClientRect();
            return r.width > 0 && r.height > 0 && !el.closest('[hidden], [aria-hidden=true], [contenteditable=true]');
          };
          const page = Number.isSafeInteger(anchor.page) && anchor.page > 0
            ? Array.from(document.querySelectorAll('[data-page-number]')).find(el => Number(el.dataset.pageNumber) === anchor.page && visible(el))
            : null;
          const blocks = Array.from((page || document).querySelectorAll(selector)).filter(visible);
          const text = el => normalize(el.innerText ?? '');
          const byID = anchor.blockID && document.getElementById(anchor.blockID);
          const path = anchor.path?.reduce((el, i) => el?.children[i], document.body);
          const paragraphs = anchor.paragraph ? blocks.filter(el => text(el).startsWith(anchor.paragraph)) : [];
          const quote = anchor.quote && normalize(anchor.quote);
          const inPage = el => el && (!page || page.contains(el)) && visible(el);
          const byPath = inPage(path) && (\#(sameDocument) || paragraphs.includes(path));
          let block = (byPath && path) || (inPage(byID) && byID) || (paragraphs.length === 1 && paragraphs[0]);
          if (quote && (!block || !text(block).includes(quote))) {
            const matches = blocks.filter(el => text(el).includes(quote));
            if (matches.length === 1) block = matches[0];
          }
          block = block || page;
          if (block) {
            block.scrollIntoView({block: 'center', behavior: 'instant'});
            if (quote) {
              const walker = document.createTreeWalker(block, NodeFilter.SHOW_TEXT);
              const locations = [];
              let content = '';
              for (let node; (node = walker.nextNode()); ) {
                if (!node.parentElement || !visible(node.parentElement) || node.parentElement.closest('script,style')) continue;
                for (let offset = 0; offset < node.length; offset++) {
                  const char = node.data[offset];
                  if (/\s/.test(char) && (!content || content.endsWith(' '))) continue;
                  content += /\s/.test(char) ? ' ' : char;
                  locations.push([node, offset]);
                }
              }
              const i = content.indexOf(quote);
              if (i >= 0) {
                const [start, first] = locations[i];
                const [end, last] = locations[i + quote.length - 1];
                const range = document.createRange();
                range.setStart(start, first);
                range.setEnd(end, last + 1);
                const selection = getSelection();
                selection.removeAllRanges();
                selection.addRange(range);
                return 'quote';
              }
            }
            return block === page ? 'page' : 'paragraph';
          }
          if (\#(allowProgress)) {
            const scroll = document.scrollingElement;
            if (scroll) scroll.scrollTo({top: Math.max(0, scroll.scrollHeight - innerHeight) * anchor.progress, behavior: 'instant'});
            return 'progress';
          }
          return 'missing';
        })(\#(position))
        """#
    }
}
