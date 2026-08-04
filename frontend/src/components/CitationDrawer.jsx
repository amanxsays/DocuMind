import { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import ReactMarkdown from 'react-markdown';
import PdfViewerModal from './PdfViewerModal';


const XIcon = () => (
  <svg className="w-4 h-4" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth="2.5">
    <path strokeLinecap="round" strokeLinejoin="round" d="M6 18L18 6M6 6l12 12" />
  </svg>
);

export default function CitationDrawer({ citations, onClose }) {
  const [activeTab, setActiveTab] = useState('all');
  const [expandedChunks, setExpandedChunks] = useState({});
  const [activePdfUrl, setActivePdfUrl] = useState(null);
  const [activePdfPage, setActivePdfPage] = useState(1);
  const [activeBoundingBoxes, setActiveBoundingBoxes] = useState([]);
  const [activeOverlayImage, setActiveOverlayImage] = useState(null);

  const [drawerWidth, setDrawerWidth] = useState(450);
  const [isResizing, setIsResizing] = useState(false);
  const [showMore, setShowMore] = useState(false);

  useEffect(() => {
    if (!citations) return;
    const handleKeyDown = (e) => {
      if (e.key === 'Escape') onClose();
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [citations, onClose]);

  useEffect(() => {
    // Reset state when citations change
    setActiveTab('all');
    setExpandedChunks({});
  }, [citations]);

  useEffect(() => {
    const handleMouseMove = (e) => {
      if (!isResizing) return;
      const newWidth = window.innerWidth - e.clientX;
      const maxWidth = window.innerWidth - 280; // Reserve space for left sidebar
      if (newWidth >= 350) {
        setDrawerWidth(Math.min(newWidth, maxWidth));
      }
    };
    const handleMouseUp = () => setIsResizing(false);

    if (isResizing) {
      document.addEventListener('mousemove', handleMouseMove);
      document.addEventListener('mouseup', handleMouseUp);
      document.body.style.userSelect = 'none'; // Prevent text selection during resize
    } else {
      document.body.style.userSelect = '';
    }

    return () => {
      document.removeEventListener('mousemove', handleMouseMove);
      document.removeEventListener('mouseup', handleMouseUp);
      document.body.style.userSelect = '';
    };
  }, [isResizing]);

  if (!citations) return null;

  // Handle both single citation (from streaming click) and grouped citations (from badges)
  const chunksToRender = citations.chunks ? citations.chunks : [citations];
  const sourceName = citations.sourceName || 'Source';

  const bestScore = Math.max(...chunksToRender.map(c => c.score || 0));
  const dynamicThreshold = bestScore > 0 ? bestScore * 0.8 : 0;
  const filteredChunks = chunksToRender.filter(c => (c.score || 0) >= dynamicThreshold);

  const API_URL = import.meta.env.VITE_API_URL || 'http://localhost:8080';

  const isWiki = (type) => type && typeof type === 'string' && type.toUpperCase().includes('WIKI');
  
  const isChunkMedia = (c) => Boolean(c.isMedia || c.isImage || c.mediaType || c.type === 'IMAGE' || c.type === 'VIDEO' || c.type === 'AUDIO');
  const isChunkWiki = (c) => isWiki(c.sourceType || citations?.sourceType || '');

  const counts = {
    all: filteredChunks.length,
    docs: filteredChunks.filter(c => !isChunkWiki(c) && !isChunkMedia(c)).length,
    media: filteredChunks.filter(c => isChunkMedia(c)).length,
    wiki: filteredChunks.filter(c => isChunkWiki(c) && !isChunkMedia(c)).length,
  };

  const tabs = [
    { id: 'all', label: 'All', count: counts.all },
    { id: 'docs', label: 'Docs', count: counts.docs },
    { id: 'media', label: 'Media', count: counts.media },
    { id: 'wiki', label: 'Wiki', count: counts.wiki },
  ];

  const displayedChunks = filteredChunks.filter(c => {
    if (activeTab === 'all') return true;
    if (activeTab === 'docs') return !isChunkWiki(c) && !isChunkMedia(c);
    if (activeTab === 'media') return isChunkMedia(c);
    if (activeTab === 'wiki') return isChunkWiki(c) && !isChunkMedia(c);
    return true;
  });

  displayedChunks.sort((a, b) => (b.score || 0) - (a.score || 0));
  const topEvidence = displayedChunks.slice(0, 2);
  const moreEvidence = displayedChunks.slice(2);

  const renderChunk = (chunk, idx) => {
    const imgUrlToUse = chunk.thumbnailUrl || chunk.mediaUrl || chunk.imageUrl;
    const resolvedImageUrl = imgUrlToUse
      ? (imgUrlToUse.startsWith('http') ? imgUrlToUse : `${API_URL}${imgUrlToUse}`)
      : null;

    const chunkSourceType = chunk.sourceType || citations.sourceType || '';
    const chunkSourceName = chunk.sourceName || sourceName;
    const chunkKey = `${chunkSourceName}-${chunk.chunkIndex}-${idx}`;
    const isExpanded = !!expandedChunks[chunkKey];
    const toggleExpand = () => setExpandedChunks(prev => ({ ...prev, [chunkKey]: !prev[chunkKey] }));

    const hasMoreExcerpt = chunk.excerpt && chunk.previewExcerpt && chunk.excerpt.length > chunk.previewExcerpt.length;
    let textToRender = chunk.previewExcerpt || chunk.excerpt || '';
    
    // Fallback logic for old payloads
    if (!textToRender && chunk.fullExcerpt) textToRender = chunk.fullExcerpt;
    if (!textToRender && chunk.previousContext && chunk.isMedia) textToRender = chunk.previousContext;
    
    // Lightweight formal highlighting: wrap matched entities in markdown bold (**)
    if (chunk.matchedEntities && Array.isArray(chunk.matchedEntities)) {
      chunk.matchedEntities.forEach(entity => {
        if (entity && entity.length > 2) {
          const regex = new RegExp(`(?<!\\*\\*)(${entity.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')})(?!\\*\\*)`, 'gi');
          textToRender = textToRender.replace(regex, '**$1**');
        }
      });
    }

    const hasMoreContext = chunk.previousContext || chunk.nextContext || hasMoreExcerpt;

    return (
      <div key={chunkKey} className="rounded-xl border border-black/10 dark:border-white/10 overflow-hidden shadow-sm mb-4 bg-white/70 dark:bg-gray-900/70 backdrop-blur-md transition-all hover:shadow-md">
        <div className="flex items-start gap-3 px-4 py-3 pb-2 border-b border-black/5 dark:border-white/5">
          <div className={`flex items-center justify-center w-8 h-8 rounded shrink-0 ${isChunkWiki(chunk) ? 'bg-indigo-50 dark:bg-indigo-900/30 text-indigo-600 dark:text-indigo-400' : isChunkMedia(chunk) ? 'bg-purple-50 dark:bg-purple-900/30 text-purple-600 dark:text-purple-400' : 'bg-blue-50 dark:bg-blue-900/30 text-blue-600 dark:text-blue-400'}`}>
            {isChunkMedia(chunk) ? (
              <svg className="w-4 h-4" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}>
                <path strokeLinecap="round" strokeLinejoin="round" d="M4 16l4.586-4.586a2 2 0 012.828 0L16 16m-2-2l1.586-1.586a2 2 0 012.828 0L20 14M14 8h.01M6 20h12a2 2 0 002-2V6a2 2 0 00-2-2H6a2 2 0 00-2 2v12a2 2 0 002 2z" />
              </svg>
            ) : isChunkWiki(chunk) ? (
              <svg className="w-4 h-4" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}>
                <path strokeLinecap="round" strokeLinejoin="round" d="M21 12a9 9 0 01-9 9m9-9a9 9 0 00-9-9m9 9H3m9 9a9 9 0 01-9-9m9 9c1.657 0 3-4.03 3-9s-1.343-9-3-9m0 18c-1.657 0-3-4.03-3-9s1.343-9 3-9m-9 9a9 9 0 019-9" />
              </svg>
            ) : (
              <svg className="w-4 h-4" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}>
                <path strokeLinecap="round" strokeLinejoin="round" d="M7 21h10a2 2 0 002-2V9.414a1 1 0 00-.293-.707l-5.414-5.414A1 1 0 0012.586 3H7a2 2 0 00-2 2v14a2 2 0 002 2z" />
              </svg>
            )}
          </div>
          <div className="flex flex-col min-w-0 pt-0.5">
            <h3 className="text-[14px] font-semibold tracking-tight truncate text-gray-900 dark:text-gray-100">
              Evidence {idx + 1}
            </h3>
            <span className="text-[12px] font-medium truncate mt-0.5 text-gray-500 dark:text-gray-400">
              {chunkSourceName} <span className="opacity-60">• {isChunkWiki(chunk) ? 'Wiki' : (isChunkMedia(chunk) ? 'Media' : (chunkSourceType || 'Documents'))}</span>
            </span>
          </div>
        </div>

        <div className="px-4 py-3">
          {chunk.isMedia && resolvedImageUrl && (
            <div className="mb-4">
              <div className="flex items-center gap-2 mb-2">
                <span className="text-[16px]">{(chunk.mediaType === 'VIDEO' || chunk.type === 'VIDEO') ? '🎥' : (chunk.mediaType === 'AUDIO' || chunk.type === 'AUDIO') ? '🎵' : '🖼'}</span>
                <span className="text-[13px] font-bold text-gray-300 capitalize">{chunk.mediaType || chunk.type || 'Image'}</span>
              </div>
              {(chunk.mediaType === 'VIDEO' || chunk.type === 'VIDEO') ? (
                (chunk.mediaUrl && chunk.mediaUrl.includes('youtube.com')) || chunk.thumbnailUrl ? (
                  <div 
                    className="relative w-full rounded-lg border max-h-[280px] bg-black overflow-hidden cursor-pointer group"
                    onClick={() => window.open(chunk.mediaUrl, '_blank', 'noopener,noreferrer')}
                  >
                     <img src={chunk.thumbnailUrl || resolvedImageUrl} alt="Video Thumbnail" className="w-full h-full object-contain opacity-80 group-hover:opacity-100 transition-opacity" />
                     <div className="absolute inset-0 flex items-center justify-center">
                        <div className="bg-red-600 rounded-lg py-2 px-4 shadow-lg group-hover:scale-110 transition-transform">
                           <svg className="w-8 h-8 text-white" fill="currentColor" viewBox="0 0 24 24"><path d="M8 5v14l11-7z"/></svg>
                        </div>
                     </div>
                  </div>
                ) : (
                  <video src={resolvedImageUrl} controls className="w-full rounded-lg border max-h-[280px] bg-black" />
                )
              ) : isAudio ? (
                 <audio src={resolvedImageUrl} controls className="w-full" />
              ) : (
                <img
                  src={resolvedImageUrl}
                  alt={chunkSourceName || 'Cited media'}
                  onClick={() => setActiveOverlayImage(chunk.mediaUrl || chunk.imageUrl || resolvedImageUrl)}
                  className="w-full rounded-lg border object-contain max-h-[280px] bg-white cursor-pointer hover:opacity-90 transition-opacity"
                  style={{ borderColor: 'var(--color-border)' }}
                  onError={(e) => { e.currentTarget.style.display = 'none'; }}
                />
              )}
              {chunk.caption && (
                <div className="mt-2 text-[13px] text-gray-400 italic">
                  {chunk.caption.replace(/^Image\b/i, isAudio ? 'Audio' : isVideo ? 'Video' : 'Image').replace(/\bimage\b/i, isAudio ? 'audio' : isVideo ? 'video' : 'image')}
                </div>
              )}
            </div>
          )}

          {/* Render matched entities */}
          {chunk.matchedEntities && (
            <div className="mb-4">
              <span className="text-[11px] font-semibold uppercase tracking-wider text-gray-400 dark:text-gray-500 block mb-1.5">Matched Entities</span>
              <div className="flex flex-wrap gap-1.5 mt-1">
                {Array.isArray(chunk.matchedEntities) ? chunk.matchedEntities.map((entity, i) => (
                  <span key={i} className="text-[11px] font-medium bg-blue-50 dark:bg-blue-900/30 text-blue-700 dark:text-blue-300 px-2 py-0.5 rounded border border-blue-200/50 dark:border-blue-700/50">
                    {entity}
                  </span>
                )) : (
                  <span className="text-[11px] font-medium bg-blue-50 dark:bg-blue-900/30 text-blue-700 dark:text-blue-300 px-2 py-0.5 rounded border border-blue-200/50 dark:border-blue-700/50">
                    {chunk.matchedEntities}
                  </span>
                )}
              </div>
            </div>
          )}

          {/* Render markdown only if it's different from the caption, or if it's not media */}
          {(!chunk.isMedia || textToRender.trim() !== (chunk.caption || '').trim()) && (
            <div className="text-[13.5px] leading-relaxed font-serif text-gray-800 dark:text-gray-200 [&>p]:mb-2 [&>ul]:ml-4 [&>ul]:list-disc [&>ol]:ml-4 [&>ol]:list-decimal [&_strong]:text-blue-700 dark:[&_strong]:text-blue-400 [&_strong]:font-semibold">
              <ReactMarkdown>{isExpanded && chunk.excerpt ? chunk.excerpt : textToRender}</ReactMarkdown>
            </div>
          )}

          {(hasMoreContext || chunk.page) && (
            <div className="mt-4 pt-3 border-t border-black/5 dark:border-white/5">
              <div className="flex items-center justify-between text-[12px] font-medium text-gray-500 dark:text-gray-400 mb-2">
                {chunk.page ? <span>Page {chunk.page}</span> : <span />}
                {hasMoreContext && (
                  <button onClick={toggleExpand} className="flex items-center gap-1.5 text-blue-600 dark:text-blue-400 hover:text-blue-700 dark:hover:text-blue-300 transition-colors bg-blue-50 dark:bg-blue-900/20 px-2.5 py-1 rounded-md">
                    {isExpanded ? (
                      <>Show Less <svg className="w-3.5 h-3.5" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}><path strokeLinecap="round" strokeLinejoin="round" d="M5 15l7-7 7 7" /></svg></>
                    ) : (
                      <>Show More <svg className="w-3.5 h-3.5" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}><path strokeLinecap="round" strokeLinejoin="round" d="M19 9l-7 7-7-7" /></svg></>
                    )}
                  </button>
                )}
              </div>

              {isExpanded && chunk.nextContext && (
                <div className="p-3.5 rounded-lg bg-gray-50 dark:bg-gray-800/50 border border-gray-200 dark:border-gray-700 mt-2 text-[13px] text-gray-700 dark:text-gray-300 font-serif leading-relaxed [&>p]:mb-2 [&>ul]:ml-4 [&>ul]:list-disc [&>ol]:ml-4 [&>ol]:list-decimal">
                  <span className="text-[10px] font-bold uppercase tracking-widest text-gray-400 block mb-2">Following Context</span>
                  <ReactMarkdown>{chunk.nextContext}</ReactMarkdown>
                </div>
              )}
              {isExpanded && chunk.previousContext && (
                <div className="p-3.5 rounded-lg bg-gray-50 dark:bg-gray-800/50 border border-gray-200 dark:border-gray-700 mt-2 text-[13px] text-gray-700 dark:text-gray-300 font-serif leading-relaxed [&>p]:mb-2 [&>ul]:ml-4 [&>ul]:list-disc [&>ol]:ml-4 [&>ol]:list-decimal">
                  <span className="text-[10px] font-bold uppercase tracking-widest text-gray-400 block mb-2">Preceding Context</span>
                  <ReactMarkdown>{chunk.previousContext}</ReactMarkdown>
                </div>
              )}
            </div>
          )}
        </div>

        <div className="px-4 py-3 bg-black/5 dark:bg-black/20 border-t border-black/5 dark:border-white/5">
          {chunk.sourceUrl || chunk.url || chunk.mediaUrl || chunk.imageUrl ? (
            <div className="flex gap-2">
              {!isChunkWiki(chunk) && !isChunkMedia(chunk) && (
                <button
                  onClick={() => {
                    const url = chunk.sourceUrl || chunk.url;
                    let resolvedUrl = url.startsWith('http') ? url : `${API_URL}${url}`;
                    if (resolvedUrl.startsWith('http') && !resolvedUrl.includes(API_URL)) {
                      resolvedUrl = `${API_URL}/api/proxy?url=${encodeURIComponent(resolvedUrl)}`;
                    }
                    let bboxes = [];
                    if (chunk.boundingBoxes) {
                      try { bboxes = typeof chunk.boundingBoxes === 'string' ? JSON.parse(chunk.boundingBoxes) : chunk.boundingBoxes; } catch (e) { }
                    }
                    setActiveBoundingBoxes(bboxes);
                    setActivePdfPage(chunk.page || 1);
                    setActivePdfUrl(resolvedUrl);
                  }}
                  className="flex-1 flex items-center justify-center py-2 rounded-md text-[13px] font-semibold border border-gray-300 dark:border-gray-600 text-gray-700 dark:text-gray-300 bg-white/50 dark:bg-gray-800/50 hover:bg-white dark:hover:bg-gray-700 transition-colors shadow-sm"
                >
                  <svg className="w-4 h-4 mr-2" fill="none" viewBox="0 0 24 24" stroke="currentColor"><path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M15 12a3 3 0 11-6 0 3 3 0 016 0z" /><path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M2.458 12C3.732 7.943 7.523 5 12 5c4.478 0 8.268 2.943 9.542 7-1.274 4.057-5.064 7-9.542 7-4.477 0-8.268-2.943-9.542-7z" /></svg>
                  View Page
                </button>
              )}

              <a
                href={chunk.sourceUrl || chunk.url || (chunk.mediaUrl?.startsWith('http') ? chunk.mediaUrl : (chunk.imageUrl?.startsWith('http') ? chunk.imageUrl : `${API_URL}${chunk.mediaUrl || chunk.imageUrl}`))}
                target="_blank"
                rel="noopener noreferrer"
                className="flex-1 flex items-center justify-center py-2 rounded-md text-[13px] font-semibold shadow-sm bg-gray-900 dark:bg-gray-100 text-white dark:text-gray-900 hover:bg-gray-800 dark:hover:bg-white transition-colors"
              >
                <svg className="w-4 h-4 mr-2" fill="none" viewBox="0 0 24 24" stroke="currentColor"><path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M10 6H6a2 2 0 00-2 2v10a2 2 0 002 2h10a2 2 0 002-2v-4M14 4h6m0 0v6m0-6L10 14" /></svg>
                {isChunkWiki(chunk) ? 'Open Source' : (isChunkMedia(chunk) ? 'Open Media' : 'Open PDF')}
              </a>
            </div>
          ) : (
            <button disabled className="flex items-center justify-center w-full py-2 rounded-md text-[13px] font-semibold border border-black/10 dark:border-white/10 opacity-50 bg-black/5 dark:bg-white/5 text-gray-500">
              Source Unavailable
            </button>
          )}
        </div>
      </div>
    );
  };

  return (
    <div
      className="absolute top-0 right-0 z-50 h-full flex flex-col drawer-slide-in shadow-[0_8px_30px_rgb(0,0,0,0.12)] backdrop-blur-xl bg-white/80 dark:bg-gray-950/80 border-l border-black/5 dark:border-white/10"
      style={{
        width: window.innerWidth < 640 ? '100%' : `${drawerWidth}px`,
        maxWidth: '100vw'
      }}
    >
      {/* Resizer Handle (desktop only) */}
      <div
        className="hidden sm:block absolute top-0 left-0 h-full w-2 -ml-1 cursor-col-resize hover:bg-blue-500/30 active:bg-blue-500/50 transition-colors z-[60]"
        onMouseDown={(e) => {
          e.preventDefault();
          setIsResizing(true);
        }}
      />
      <div
        className="flex items-center justify-between px-5 pt-4 pb-3 shrink-0 border-b border-black/5 dark:border-white/5 bg-white/40 dark:bg-black/20"
      >
        <div className="flex flex-col min-w-0 gap-0.5">
          <h2 className="text-[17px] font-semibold tracking-tight text-gray-900 dark:text-gray-100">
            Sources
          </h2>
          <span className="text-[12.5px] font-medium text-gray-500 dark:text-gray-400">
            {chunksToRender.length} reference{chunksToRender.length !== 1 ? 's' : ''} pulled
          </span>
        </div>
        <button
          onClick={onClose}
          className="p-2 rounded-full hover:bg-black/5 dark:hover:bg-white/10 transition-colors text-gray-500 hover:text-gray-700 dark:hover:text-gray-300"
        >
          <XIcon />
        </button>
      </div>

      <div
        className="flex items-center gap-5 px-5 pt-1 shrink-0 overflow-x-auto border-b border-black/5 dark:border-white/5 bg-white/40 dark:bg-black/20"
      >
        {tabs.map(tab => {
          const isActive = activeTab === tab.id;
          return (
            <button
              key={tab.id}
              onClick={() => setActiveTab(tab.id)}
              className={`flex items-center gap-2 pb-3 pt-2 border-b-[2.5px] transition-colors whitespace-nowrap ${isActive ? 'border-blue-600 dark:border-blue-400 text-blue-700 dark:text-blue-300 font-semibold' : 'border-transparent text-gray-500 hover:text-gray-700 dark:hover:text-gray-300 font-medium hover:border-black/10 dark:hover:border-white/10'}`}
            >
              <span className="text-[13px]">{tab.label}</span>
              <span
                className={`flex items-center justify-center min-w-[20px] h-[20px] px-1 rounded-full text-[10px] font-bold ${isActive ? 'bg-blue-100 dark:bg-blue-900/40 text-blue-700 dark:text-blue-300' : 'bg-black/5 dark:bg-white/5 text-gray-500'}`}
              >
                {tab.count}
              </span>
            </button>
          );
        })}
      </div>

      <div className="flex-1 overflow-y-auto px-5 py-5 space-y-2">
        {topEvidence.length > 0 && (
          <div className="mb-6">
            <h3 className="text-[11px] font-bold uppercase tracking-widest text-gray-400 dark:text-gray-500 mb-4 px-1 pb-2 border-b border-black/5 dark:border-white/5">
              Top Evidence
            </h3>
            {topEvidence.map((chunk, idx) => renderChunk(chunk, idx))}
          </div>
        )}

        {moreEvidence.length > 0 && (
          <div className="mt-2 pt-2">
            <button
              onClick={() => setShowMore(!showMore)}
              className="w-full flex items-center justify-between px-5 py-3.5 rounded-xl border border-black/5 dark:border-white/5 bg-white/50 dark:bg-gray-800/50 hover:bg-white dark:hover:bg-gray-800 transition-all text-[13px] font-semibold text-gray-700 dark:text-gray-300 shadow-sm hover:shadow"
            >
              <span className="flex items-center gap-1.5">
                More Evidence <span className="opacity-60 font-medium">({moreEvidence.length})</span>
              </span>
              <svg className={`w-4 h-4 transition-transform duration-300 ${showMore ? 'rotate-180' : ''}`} fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth={2}>
                <path strokeLinecap="round" strokeLinejoin="round" d="M19 9l-7 7-7-7" />
              </svg>
            </button>

            {showMore && (
              <div className="mt-4 space-y-4">
                {moreEvidence.map((chunk, idx) => renderChunk(chunk, idx + topEvidence.length))}
              </div>
            )}
          </div>
        )}
      </div>

      {activePdfUrl && (
        <PdfViewerModal
          url={activePdfUrl}
          boundingBoxes={activeBoundingBoxes}
          targetPage={activePdfPage}
          onClose={() => setActivePdfUrl(null)}
        />
      )}

      {activeOverlayImage && createPortal(
        <div
          className="fixed inset-0 z-[100] bg-black/80 flex items-center justify-center p-4 cursor-pointer"
          onClick={() => setActiveOverlayImage(null)}
        >
          <img
            src={activeOverlayImage}
            alt="Enlarged view"
            className="max-w-full max-h-full object-contain rounded-md shadow-2xl cursor-default"
            onClick={(e) => e.stopPropagation()}
          />
          <button
            className="absolute top-4 right-4 text-white hover:text-gray-300 p-2 bg-black/50 rounded-full"
            onClick={() => setActiveOverlayImage(null)}
          >
            <XIcon />
          </button>
        </div>,
        document.body
      )}
    </div>
  );
}

