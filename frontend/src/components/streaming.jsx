import React, { useMemo, useState, useEffect } from 'react';
import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import rehypeRaw from 'rehype-raw';
import katex from 'katex';
import 'katex/dist/katex.min.css';
import MermaidChart from './MermaidChart';
import AccentureLoader from './AccentureLoader.jsx';
import DocPreparationCard from './DocPreparationCard.jsx';

/**
 * Pre-renders all LaTeX math to HTML using KaTeX BEFORE the text
 * enters the markdown parser. This is the same strategy Claude and
 * ChatGPT use — the markdown parser never sees dollar signs or
 * backslashes, so remark-gfm can't strip them inside tables.
 */
function preRenderMath(text) {
  if (!text) return text;

  // 1. Block math: $$...$$
  text = text.replace(/\$\$([\s\S]+?)\$\$/g, (_, tex) => {
    try {
      const html = katex.renderToString(tex.trim(), {
        displayMode: true,
        throwOnError: false,
      });
      return `<div class="math-block">${html}</div>`;
    } catch {
      return `$$${tex}$$`;
    }
  });

  // 2. Inline math: $...$
  //    Skips currency patterns like $100 or $5.99
  text = text.replace(/(?<!\$)\$(?!\$)((?:[^$\\]|\\.)+?)\$(?!\$)/g, (match, tex) => {
    if (/^\d[\d,.]*$/.test(tex.trim())) return match;
    try {
      return katex.renderToString(tex.trim(), {
        displayMode: false,
        throwOnError: false,
      });
    } catch {
      return match;
    }
  });

  return text;
}


export default function Streaming({ text, isStreaming, citations = [], visuals = [], onCitationClick, isProcessingUpload, ingestionStatus, pendingFiles }) {



  // Throttle the incoming text to avoid excessive ReactMarkdown re-renders
  const [throttledText, setThrottledText] = useState(text);
  const lastUpdateTime = React.useRef(Date.now());

  useEffect(() => {
    if (!isStreaming) {
      setThrottledText(text);
      return;
    }
    
    const now = Date.now();
    if (now - lastUpdateTime.current >= 50) {
      setThrottledText(text);
      lastUpdateTime.current = now;
    } else {
      const timer = setTimeout(() => {
        setThrottledText(text);
        lastUpdateTime.current = Date.now();
      }, 50 - (now - lastUpdateTime.current));
      return () => clearTimeout(timer);
    }
  }, [text, isStreaming]);

  const processedText = useMemo(() => {
    if (!throttledText) return '';
    const parts = throttledText.split(/(```[\s\S]*?```)/g);
    return parts.map((part, index) => {
      if (index % 2 === 0) {
        let replaced = part.replace(/\[((?:CITE:\s*)?[A-Z0-9_]+(?:\s*,\s*(?:CITE:\s*)?[A-Z0-9_]+)*)\]/gi, (match, p1) => {
          const ids = p1.split(',').map(s => s.replace(/CITE:\s*/gi, '').trim()).filter(Boolean);
          if (ids.length === 0) return match;
          
          return ids.map(id => {
            if (id.toUpperCase().startsWith('IMG_')) {
              // We use a clean text label, the SVG icon is added by the custom link renderer
              return `[IMG ${id.replace('IMG_', '')}](#img-${id})`;
            }
            return `[${id}](#cite-${id})`;
          }).join(' ');
        });
        
        // Fix LLM markdown spacing bugs (e.g., "** Nataraja:**" or "**Text **")
        replaced = replaced.replace(/\*\*\s*([^*]+?)\s*\*\*/g, '**$1**');
        
        // Fix missing spaces after headers (e.g., "###**The..." -> "### **The...")
        replaced = replaced.replace(/(^|\n)(#{1,6})(?=[^\s#])/g, '$1$2 ');

        // Pre-render math to HTML before markdown parsing
        replaced = preRenderMath(replaced);
        
        return replaced;
      }
      return part;
    }).join('');
  }, [throttledText]);

  const components = useMemo(() => ({
    a: ({ node, ...props }) => {
      if (props.href && props.href.startsWith('#cite-')) {
        const citeIndex = parseInt(props.href.replace('#cite-', ''), 10);
        const citation = citations && citations.find(c => c.citationNumber === citeIndex);
        if (citation) {
          return (
            <button
              type="button"
              onClick={(e) => { e.preventDefault(); onCitationClick(citation); }}
              className="inline-flex items-center justify-center bg-blue-500/15 hover:bg-blue-500/25 text-blue-400 text-[10px] font-bold px-1.5 py-0.5 rounded-md mx-1 align-super transition-all cursor-pointer shadow-sm border border-blue-500/20"
              title={`Source: ${citation.sourceName}`}
            >
              {citeIndex}
            </button>
          );
        } else {
          return <span className="inline-flex items-center justify-center bg-gray-500/10 text-gray-500 text-[10px] font-bold px-1.5 py-0.5 rounded-md mx-1 align-super border border-gray-500/20">{citeIndex}</span>;
        }
      }
      if (props.href && props.href.startsWith('#img-')) {
        const imgId = props.href.replace('#img-', '');
        const visual = visuals && visuals.find(v => v.stableId === imgId);
        if (visual) {
          return (
            <button
              type="button"
              onClick={(e) => { e.preventDefault(); onCitationClick(visual); }}
              className="inline-flex items-center justify-center bg-purple-500/15 hover:bg-purple-500/25 text-purple-400 text-[10px] font-bold px-1.5 py-0.5 rounded-md mx-1 align-super transition-all cursor-pointer shadow-sm border border-purple-500/20"
              title={`Image from: ${visual.sourceDocument}`}
            >
              <svg className="w-3 h-3 mr-0.5" fill="none" viewBox="0 0 24 24" stroke="currentColor">
                <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2.5" d="M4 16l4.586-4.586a2 2 0 012.828 0L16 16m-2-2l1.586-1.586a2 2 0 012.828 0L20 14M14 8h.01M6 20h12a2 2 0 002-2V6a2 2 0 00-2-2H6a2 2 0 00-2 2v12a2 2 0 002 2z" />
              </svg>
              {props.children}
            </button>
          );
        } else {
          return (
            <span className="inline-flex items-center justify-center bg-gray-500/10 text-gray-500 text-[10px] font-bold px-1.5 py-0.5 rounded-md mx-1 align-super border border-gray-500/20">
              <svg className="w-3 h-3 mr-0.5 opacity-70" fill="none" viewBox="0 0 24 24" stroke="currentColor">
                <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2.5" d="M4 16l4.586-4.586a2 2 0 012.828 0L16 16m-2-2l1.586-1.586a2 2 0 012.828 0L20 14M14 8h.01M6 20h12a2 2 0 002-2V6a2 2 0 00-2-2H6a2 2 0 00-2 2v12a2 2 0 002 2z" />
              </svg>
              {props.children}
            </span>
          );
        }
      }
      return <a {...props} target="_blank" rel="noopener noreferrer" className="text-blue-500 hover:underline" />;
    },
    img: ({ src, alt, ...props }) => {
      let realSrc = src;
      // Allow http, root-relative, data, and file-proxy URLs
      if (!src?.startsWith('http') && !src?.startsWith('/') && !src?.startsWith('data:') && !src?.startsWith('file-proxy')) {
        const visual = visuals?.find(v => v.caption?.includes(alt) || v.semanticId?.includes(alt) || v.semanticId === src);
        if (visual) {
          realSrc = visual.thumbnailUrl || visual.imageUrl || src;
        } else {
          return null;
        }
      }
      return <img src={realSrc} alt={alt} {...props} className="max-w-full rounded-md shadow-sm my-2" />;
    },
    pre: ({ node, children, ...props }) => {
      const hasMermaid = String(node?.children?.[0]?.properties?.className || '').includes('language-mermaid');
      if (hasMermaid) {
        return <>{children}</>;
      }
      return <pre {...props}>{children}</pre>;
    },
    code: ({ node, inline, className, children, ...props }) => {
      const match = /language-(\w+)/.exec(className || '');
      if (!inline && match && match[1] === 'mermaid') {
        return <MermaidChart chart={String(children).replace(/\n$/, '')} isStreaming={isStreaming} />;
      }
      return (
        <code className={className} {...props}>
          {children}
        </code>
      );
    }
  }), [citations, visuals, onCitationClick, isStreaming]);

  return (
    <div className="streaming-markdown prose dark:prose-invert max-w-none text-[15.5px] leading-relaxed break-words">
      {processedText && (
        <ReactMarkdown 
          remarkPlugins={[remarkGfm]} 
          rehypePlugins={[rehypeRaw]}
          components={components}
        >
          {processedText}
        </ReactMarkdown>
      )}
      {isStreaming && !processedText && (isProcessingUpload || (pendingFiles && pendingFiles.length > 0) || ingestionStatus) ? (() => {
        let docs = [];
        if (pendingFiles && pendingFiles.length > 0) {
           docs = pendingFiles.map((f, i) => ({
             jobId: f.jobId || `pending-${i}`,
             filename: f.filename || f.name || f.file?.name,
             state: f.status === 'done' ? 'READY' : f.status === 'error' ? 'FAILED' : 'QUEUED'
           }));
        } else {
           try { docs = JSON.parse(ingestionStatus || '[]'); } catch(e) {}
        }

        if (!Array.isArray(docs) || docs.length === 0) {
          return <AccentureLoader className="w-7 h-7 align-middle ml-2" style={{ transform: 'translateY(-3px)' }} />;
        }

        return <DocPreparationCard docs={docs} />;
      })() : isStreaming ? (
        <AccentureLoader className="w-7 h-7 align-middle ml-2" style={{ transform: 'translateY(-3px)' }} />
      ) : null}
    </div>
  );
}