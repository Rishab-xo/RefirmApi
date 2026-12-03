import ReactMarkdown, { type Components } from 'react-markdown';
import rehypeSanitize from 'rehype-sanitize';
import remarkGfm from 'remark-gfm';

/**
 * Renders untrusted Markdown (AI output, user content) safely:
 * - raw HTML is never rendered (react-markdown default),
 * - the resulting tree is sanitized (rehype-sanitize),
 * - unsafe URL schemes are dropped (react-markdown urlTransform),
 * - links open in a new tab with no access to this page.
 */
const baseComponents: Components = {
  a: ({ href, children }) => (
    <a href={href} target="_blank" rel="noopener noreferrer nofollow">
      {children}
    </a>
  ),
};

interface SafeMarkdownProps {
  children: string;
  /** Optional element overrides (links always keep the safe behaviour above). */
  components?: Omit<Components, 'a'>;
}

export function SafeMarkdown({ children, components }: SafeMarkdownProps) {
  return (
    <ReactMarkdown
      remarkPlugins={[remarkGfm]}
      rehypePlugins={[rehypeSanitize]}
      components={components ? { ...components, ...baseComponents } : baseComponents}
    >
      {children}
    </ReactMarkdown>
  );
}
