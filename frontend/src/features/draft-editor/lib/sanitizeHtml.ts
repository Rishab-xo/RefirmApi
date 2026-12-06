import sanitizeHtmlLib, { type Attributes, type IFrame } from 'sanitize-html';

export interface SanitizeHtmlOptions {
  /** Strictly strip external image URLs (`http:`/`https:`/`//`) and CSS `@import`/`url(...)` to prevent SSRF in PDF rendering. */
  pdfStrict?: boolean;
  /** Preserve benign `<style>` blocks (needed when sanitizing a full standalone printable HTML5 document server-side). */
  allowStyleTags?: boolean;
}

const SAFE_DATA_IMAGE_RE = /^data:image\/(?:png|jpeg|jpg|webp|gif);base64,[a-z0-9+/=\s]+$/i;
const SAFE_HTTP_OR_DATA_IMG_RE =
  /^(?:https?:\/\/|data:image\/(?:png|jpeg|jpg|webp|gif);base64,[a-z0-9+/=\s]+$)/i;

const BASE_ALLOWED_TAGS = [
  'html',
  'head',
  'meta',
  'title',
  'body',
  'div',
  'span',
  'p',
  'br',
  'hr',
  'h1',
  'h2',
  'h3',
  'h4',
  'h5',
  'h6',
  'strong',
  'b',
  'em',
  'i',
  'u',
  's',
  'del',
  'ins',
  'mark',
  'sup',
  'sub',
  'blockquote',
  'pre',
  'code',
  'ul',
  'ol',
  'li',
  'a',
  'table',
  'thead',
  'tbody',
  'tfoot',
  'tr',
  'th',
  'td',
  'colgroup',
  'col',
  'img',
];

function decodeCssEscapesAndStripComments(css: string): string {
  // Collapse CSS hex escapes (`\75` -> `u`) and remove `/*...*/` comments before inspecting rules.
  return css
    .replace(/\/\*[\s\S]*?\*\//g, ' ')
    .replace(/\\([0-9a-fA-F]{1,6})\s?/g, (_m, hex: string) => {
      const code = Number.parseInt(hex, 16);
      return Number.isFinite(code) && code > 0 && code <= 0x10ffff
        ? String.fromCodePoint(code)
        : '';
    })
    .replace(/\\(.)/g, '$1');
}

function sanitizeInlineStyleValue(rawStyle: string, pdfStrict: boolean): string {
  const normalized = decodeCssEscapesAndStripComments(rawStyle);
  let safe = normalized.replace(/expression\s*\([^)]*\)/gi, '');
  if (pdfStrict) {
    safe = safe.replace(/url\s*\([^)]*\)/gi, 'none');
  } else {
    safe = safe.replace(/url\s*\(\s*['"]?\s*(?:javascript:|vbscript:|data:)/gi, 'none(');
  }
  return safe.trim();
}

function sanitizeCssStylesheet(cssText: string, pdfStrict: boolean): string {
  const normalized = decodeCssEscapesAndStripComments(cssText);
  let safe = normalized
    .replace(/@import\b[^;{}]*(?:;|\{[\s\S]*?\})?/gi, '')
    .replace(/expression\s*\([^)]*\)/gi, '');

  if (pdfStrict) {
    safe = safe.replace(/url\s*\([^)]*\)/gi, 'none');
  }
  return safe;
}

/**
 * HTML5 AST-based sanitizer powered by `sanitize-html` (`htmlparser2`).
 * Blocks scripts, SVG/frames/forms, event handlers, obfuscated URIs, and outbound SSRF vectors in CSS/images.
 */
export function sanitizeHtml(html: string, options: SanitizeHtmlOptions = {}): string {
  if (!html) return '';
  const pdfStrict = Boolean(options.pdfStrict);
  const allowStyleTags = Boolean(options.allowStyleTags);
  const hasDoctype = /^\s*<!doctype\s+html>/i.test(html);

  const allowedTags = allowStyleTags ? [...BASE_ALLOWED_TAGS, 'style'] : BASE_ALLOWED_TAGS;

  const sanitizeTagAttributes = (tagName: string, attribs: Attributes) => {
    const next: Attributes = { ...attribs };

    // Drop any lingering event handlers or SSRF resource attributes
    for (const key of Object.keys(next)) {
      const lower = key.toLowerCase();
      if (
        lower.startsWith('on') ||
        lower === 'srcset' ||
        lower === 'poster' ||
        lower === 'xlink:href' ||
        lower === 'background'
      ) {
        delete next[key];
      }
    }

    if (typeof next.style === 'string') {
      const cleanedStyle = sanitizeInlineStyleValue(next.style, pdfStrict);
      if (cleanedStyle) {
        next.style = cleanedStyle;
      } else {
        delete next.style;
      }
    }

    if (tagName === 'img') {
      const src = typeof next.src === 'string' ? next.src.trim() : '';
      const valid = pdfStrict ? SAFE_DATA_IMAGE_RE.test(src) : SAFE_HTTP_OR_DATA_IMG_RE.test(src);
      if (!valid) {
        delete next.src;
      } else {
        next.src = src;
      }
    }

    if (tagName === 'meta' && ('http-equiv' in next || 'HTTP-EQUIV' in next)) {
      delete next['http-equiv'];
      delete next['HTTP-EQUIV'];
      delete next.content;
    }

    return { tagName, attribs: next };
  };

  const sanitizedRaw = sanitizeHtmlLib(html, {
    allowedTags,
    allowVulnerableTags: allowStyleTags,
    enforceHtmlBoundary: false,
    parseStyleAttributes: false,
    allowProtocolRelative: false,
    allowedSchemes: ['http', 'https', 'mailto'],
    allowedSchemesByTag: {
      a: ['http', 'https', 'mailto'],
      img: pdfStrict ? ['data'] : ['http', 'https', 'data'],
    },
    allowedAttributes: {
      '*': ['class', 'id', 'style', 'title', 'lang', 'dir', 'data-*'],
      a: ['href', 'target', 'rel'],
      img: ['src', 'alt', 'width', 'height'],
      td: ['colspan', 'rowspan'],
      th: ['colspan', 'rowspan'],
      ol: ['start', 'type'],
      li: ['value'],
      meta: ['charset', 'name', 'content'],
    },
    nonTextTags: ['script', 'textarea', 'option', 'noscript'],
    transformTags: {
      '*': sanitizeTagAttributes,
    },
    exclusiveFilter: (frame: IFrame) => {
      if (frame.tag === 'img' && !frame.attribs.src) {
        return true;
      }
      if (frame.tag === 'meta' && !frame.attribs.charset && !frame.attribs.name) {
        return true;
      }
      return false;
    },
  });

  // `sanitize-html` emits raw `<style>` text verbatim without `textFilter`; sanitize ONLY AST-validated `<style>` blocks here.
  const sanitized = allowStyleTags
    ? sanitizedRaw.replace(
        /(<style\b[^>]*>)([\s\S]*?)(<\/style>)/gi,
        (_m, openTag: string, cssText: string, closeTag: string) =>
          `${openTag}${sanitizeCssStylesheet(cssText, pdfStrict).replace(/</g, '\\3c ')}${closeTag}`,
      )
    : sanitizedRaw;

  if (hasDoctype && !/^\s*<!doctype\s+html>/i.test(sanitized)) {
    return `<!DOCTYPE html>\n${sanitized}`;
  }
  return sanitized;
}
