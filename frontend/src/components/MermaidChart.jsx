import React, { useEffect, useState, useRef, memo } from 'react';
import mermaid from 'mermaid';
import Modal from './Modal.jsx';

// Initialize mermaid once with layout and font optimization
mermaid.initialize({
  startOnLoad: false,
  theme: 'dark',
  securityLevel: 'loose',
  fontFamily: '"Space Grotesk", system-ui, -apple-system, sans-serif',
  themeVariables: {
    fontSize: '12px',
    clusterBkg: 'transparent',
    clusterBorder: 'rgba(255, 255, 255, 0.2)',
  },
  suppressErrorRendering: true,
  flowchart: {
    useMaxWidth: false,
    htmlLabels: true,
    curve: 'basis',
  },
});

const mermaidCache = new Map();

const MermaidChart = memo(({ chart, isStreaming }) => {
  // Strip hardcoded LLM colors so the beautiful, accessible default theme takes over
  const trimmedChart = chart
    ?.replace(/“/g, '"')
    ?.replace(/”/g, '"')
    ?.replace(/‘/g, "'")
    ?.replace(/’/g, "'")
    ?.replace(/^.*style\s+.*$/gm, '')
    ?.replace(/^.*classDef\s+.*$/gm, '')
    ?.replace(/^.*class\s+[a-zA-Z0-9_,-]+\s+[a-zA-Z0-9_,-]+.*$/gm, '')
    ?.trim();

  // Detect current theme mode to render correct stroke colors
  const isDarkMode = document.documentElement.classList.contains('dark');
  const cacheKey = trimmedChart ? `${isDarkMode ? 'dark' : 'light'}-${trimmedChart}` : null;

  const [error, setError] = useState(null);
  const [svgContent, setSvgContent] = useState(() => {
    return cacheKey && mermaidCache.has(cacheKey) ? mermaidCache.get(cacheKey) : '';
  });
  const [isLoading, setIsLoading] = useState(!svgContent && !isStreaming);
  const [isModalOpen, setIsModalOpen] = useState(false);
  const offscreenRef = useRef(null);

  useEffect(() => {
    let isMounted = true;

    if (!trimmedChart || isStreaming || (cacheKey && mermaidCache.has(cacheKey))) {
      return;
    }

    const renderChart = async () => {
      const id = `mermaid-${Math.random().toString(36).substring(2, 9)}`;
      try {
        setIsLoading(true);
        setError(null);

        // Dynamically initialize theme just before render
        mermaid.initialize({
          startOnLoad: false,
          theme: isDarkMode ? 'dark' : 'default',
          securityLevel: 'loose',
          fontFamily: '"Space Grotesk", system-ui, -apple-system, sans-serif',
          themeVariables: { 
            fontSize: '12px',
            clusterBkg: 'transparent',
            clusterBorder: isDarkMode ? 'rgba(255, 255, 255, 0.2)' : 'rgba(0, 0, 0, 0.2)',
          },
          suppressErrorRendering: true,
          flowchart: { useMaxWidth: false, htmlLabels: true, curve: 'basis' },
        });

        // Pass offscreen container to mermaid.render so DOM measurements happen without triggering body reflow jitter
        const container = offscreenRef.current || undefined;
        const { svg } = await mermaid.render(id, trimmedChart, container);

        if (isMounted) {
          mermaidCache.set(cacheKey, svg);
          setSvgContent(svg);
          setIsLoading(false);
        }

        // Clean up temporary DOM elements created inside offscreen container
        if (container) {
          container.innerHTML = '';
        }
      } catch (err) {
        console.error("Mermaid Render Error:", err);
        if (isMounted) {
          setError(err.message || String(err));
          setIsLoading(false);
        }
      }
    };

    renderChart();

    return () => {
      isMounted = false;
    };
  }, [chart, isStreaming]);

  // If streaming, show the raw code block gracefully without attempting to render
  if (isStreaming) {
    return (
      <div className="my-4">
        <div className="p-4 rounded-xl text-sm font-mono overflow-x-auto whitespace-pre bg-black/20 border border-white/5 text-gray-300">
          {chart}
        </div>
      </div>
    );
  }

  if (error) {
    return (
      <div className="my-4">
        <div className="text-red-400 text-xs mb-1 px-1 font-medium">Unable to render diagram (Invalid syntax):</div>
        <div className="p-4 rounded-xl text-[10px] font-mono overflow-x-auto whitespace-pre bg-red-900/50 border border-red-500/20 text-red-200 mb-2">
          {String(error)}
        </div>
        <div className="p-4 rounded-xl text-sm font-mono overflow-x-auto whitespace-pre bg-red-500/10 border border-red-500/20 text-red-400">
          {chart}
        </div>
      </div>
    );
  }

  if (!svgContent && isLoading) {
    return (
      <div className="my-4 p-8 flex items-center justify-center min-h-[140px] bg-black/20 rounded-xl border border-white/5 animate-pulse">
        <div className="flex items-center gap-2 text-xs text-gray-400 font-mono">
          <svg className="w-4 h-4 animate-spin text-blue-400" fill="none" viewBox="0 0 24 24">
            <circle className="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" strokeWidth="4" />
            <path className="opacity-75" fill="currentColor" d="M4 12a8 8 0 018-8V0C5.373 0 0 5.373 0 12h4z" />
          </svg>
          Rendering diagram...
        </div>
      </div>
    );
  }

  if (!svgContent) {
    return null;
  }

  return (
    <>
      {/* Hidden offscreen container for Mermaid render measurement */}
      <div
        ref={offscreenRef}
        style={{
          position: 'absolute',
          top: '-9999px',
          left: '-9999px',
          visibility: 'hidden',
          width: '0',
          height: '0',
          overflow: 'hidden',
          pointerEvents: 'none',
          fontSize: '12px',
        }}
      />

      <div className="relative group my-4 rounded-xl border border-white/10 overflow-hidden bg-black/20 shadow-lg">
        <div className="flex items-center justify-between px-4 py-2 bg-black/40 border-b border-white/5 text-xs text-gray-400 font-mono">
          <span className="flex items-center gap-2">
            <svg className="w-4 h-4 text-blue-400" fill="none" viewBox="0 0 24 24" stroke="currentColor">
              <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2" d="M7 16V4m0 0L3 8m4-4l4 4m6 0v12m0 0l4-4m-4 4l-4-4" />
            </svg>
            Mermaid Diagram
          </span>
          <div className="flex items-center gap-3">
             <button onClick={() => {
                const blob = new Blob([svgContent], {type: 'image/svg+xml'});
                const url = URL.createObjectURL(blob);
                const a = document.createElement('a');
                a.href = url;
                a.download = 'diagram.svg';
                a.click();
             }} className="hover:text-white transition-colors flex items-center gap-1 cursor-pointer" title="Download SVG">
                <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2"><path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M7 10l5 5 5-5M12 15V3"/></svg>
                Download
             </button>
             <button onClick={() => navigator.clipboard.writeText(chart)} className="hover:text-white transition-colors flex items-center gap-1 cursor-pointer" title="Copy Mermaid Code">
                <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2"><rect x="9" y="9" width="13" height="13" rx="2" ry="2"></rect><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"></path></svg>
                Copy
             </button>
             <button onClick={() => setIsModalOpen(true)} className="hover:text-white transition-colors flex items-center gap-1 cursor-pointer" title="Fullscreen">
                <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2"><path d="M15 3h6v6M9 21H3v-6M21 3l-7 7M3 21l7-7"/></svg>
                Expand
             </button>
          </div>
        </div>
        <div
          className="mermaid-chart py-6 px-4 overflow-x-auto w-full bg-transparent transition-opacity duration-300 opacity-100"
          dangerouslySetInnerHTML={{ __html: svgContent }}
        />
      </div>

      {isModalOpen && (
        <div 
          className="fixed inset-0 z-[100] flex items-center justify-center p-4 sm:p-8 animate-fade-in-up" 
          style={{ backgroundColor: 'rgba(0,0,0,0.85)', backdropFilter: 'blur(8px)' }}
          onClick={() => setIsModalOpen(false)}
        >
          <button 
            className="absolute top-4 right-4 sm:top-6 sm:right-6 text-white/50 hover:text-white bg-black/50 hover:bg-black p-3 rounded-full backdrop-blur-md transition-all cursor-pointer shadow-lg border border-white/10 z-50"
            onClick={() => setIsModalOpen(false)}
            title="Close Preview"
          >
            <svg className="w-5 h-5 sm:w-6 sm:h-6" fill="none" viewBox="0 0 24 24" stroke="currentColor">
              <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2" d="M6 18L18 6M6 6l12 12" />
            </svg>
          </button>
          <div
            className="mermaid-chart overflow-auto w-full h-full p-4 sm:p-8 bg-transparent"
            onClick={(e) => e.stopPropagation()}
            dangerouslySetInnerHTML={{ __html: svgContent }}
          />
        </div>
      )}
    </>
  );
});

export default MermaidChart;

