import React, { memo, useState } from 'react';
import ThinkingProcess from './ThinkingProcess.jsx';
import EvidenceDeck from './EvidenceDeck.jsx';
import Streaming from './streaming.jsx';

const ChatMessage = memo(function ChatMessage({ msg, isStreaming, setActiveCitation, onConceptClick, showSuggestBulb, onSuggestQuestions, isGeneratingQuestions, isProcessingUpload, ingestionStatus, pendingFiles }) {
  const [activeOverlayImage, setActiveOverlayImage] = useState(null);
  const isBot = msg.role === 'ASSISTANT';

  const extractedImages = [];
  if (msg.text) {
    const mdImageRegex = /!\[([^\]]*)\]\(([^)]+)\)/g;
    let match;
    while ((match = mdImageRegex.exec(msg.text)) !== null) {
      const url = match[2];
      if (url.startsWith('http') || url.startsWith('data:') || url.startsWith('/') || url.startsWith('file-proxy')) {
        extractedImages.push({
          semanticId: url,
          imageUrl: url,
          caption: match[1] || 'Extracted image',
        });
      }
    }
  }

  const allVisuals = [...(msg.visuals || []), ...extractedImages].reduce((acc, curr) => {
    if (curr.imageUrl && !acc.some(v => v.imageUrl === curr.imageUrl)) {
      acc.push(curr);
    }
    return acc;
  }, []);

  const attributedImageIds = React.useMemo(() => {
    const ids = new Set();
    if (msg.evidenceGraph && msg.evidenceGraph.payload && msg.evidenceGraph.payload.paragraphs) {
      msg.evidenceGraph.payload.paragraphs.forEach(p => {
        if (p.evidence && p.evidence.media) {
          p.evidence.media.forEach(img => {
            if (img.score > 0.5) ids.add(img.id);
          });
        }
      });
    }
    return ids;
  }, [msg.evidenceGraph]);

  const textCitedImageIds = React.useMemo(() => {
    const ids = new Set();
    if (msg.text) {
      // Whitelist: only match [MEDIA_01] style IDs explicitly — nothing else
      const mediaRegex = /\[([A-Z]+_\d+)(?:\s*,\s*[A-Z]+_\d+)*\]/gi;
      const bareImgRegex = /\b[A-Z]+_\d+\b/gi;
      let match;
      while ((match = mediaRegex.exec(msg.text)) !== null) {
        const parts = match[0].slice(1,-1).split(',').map(s => s.trim()).filter(Boolean);
        parts.forEach(id => ids.add(id.toUpperCase()));
      }
      while ((match = bareImgRegex.exec(msg.text)) !== null) {
        ids.add(match[0].toUpperCase());
      }
    }
    return ids;
  }, [msg.text]);

  const citedVisuals = React.useMemo(() => {
    return allVisuals.filter(v => !v.stableId || attributedImageIds.has(v.stableId) || textCitedImageIds.has(v.stableId));
  }, [allVisuals, attributedImageIds, textCitedImageIds]);

  const handleCitationClick = React.useCallback((clickedItem) => {
    if (!msg.text) return setActiveCitation(clickedItem);

    const paragraphs = msg.text.split(/\n\s*\n/);
    
    let clickedIdStr = null;
    let clickedImageId = null;
    if (clickedItem.stableId) {
      clickedImageId = clickedItem.stableId;
    } else if (clickedItem.citationNumber !== undefined) {
      clickedIdStr = String(clickedItem.citationNumber);
    }
    
    let targetParagraphIndex = -1;
    let targetParagraph = null;

    if (clickedIdStr) {
      targetParagraphIndex = paragraphs.findIndex(p => p.includes(clickedIdStr));
    } else if (clickedImageId && msg.evidenceGraph?.payload?.paragraphs) {
      targetParagraphIndex = msg.evidenceGraph.payload.paragraphs.findIndex(p => 
        p.evidence?.media?.some(img => img.id === clickedImageId && img.score > 0.5)
      );
    }

    if (targetParagraphIndex === -1) {
      if (clickedItem.imageUrl) return setActiveOverlayImage(clickedItem.imageUrl);
      return setActiveCitation(clickedItem);
    }
    
    targetParagraph = paragraphs[targetParagraphIndex];
    
    const textIds = new Set();
    const imgIds = new Set();
    
    // 1. Extract text citations deterministically from the paragraph
    // Only match numeric IDs like [1], [CITE:2] or media IDs like [MEDIA_01]
    const combinedRegex = /\[((?:CITE:\s*)?\d+|MEDIA_\d+)(?:\s*,\s*(?:(?:CITE:\s*)?\d+|MEDIA_\d+))*\]/gi;
    let match;
    while ((match = combinedRegex.exec(targetParagraph)) !== null) {
      const parts = match[0].slice(1,-1).split(',').map(s => s.replace(/CITE:\s*/gi, '').trim()).filter(Boolean);
      parts.forEach(p => {
        if (/^MEDIA_\d+$/i.test(p)) {
          imgIds.add(p.toUpperCase());
        } else {
          const n = parseInt(p, 10);
          if (!isNaN(n)) textIds.add(n);
        }
      });
    }
    
    // 2. Extract media citations from the evidence graph for this paragraph
    if (msg.evidenceGraph?.payload?.paragraphs) {
      const pData = msg.evidenceGraph.payload.paragraphs[targetParagraphIndex]; // The evidence graph array is 1-to-1 with split paragraphs (0-indexed array vs 0-indexed split) Wait, the backend uses validParagraphs, which filters empty ones. Let's match IDs.
      // Wait, in backend `id` is `pIdx + 1`. So we should match on `pData.id === targetParagraphIndex + 1` if we don't filter empty paragraphs. But let's just find the pData by assuming index matches if we filter empty paragraphs here.
    }
    
    // Actually, backend filters empty paragraphs:
    const validParagraphs = paragraphs.map(p => p.trim()).filter(p => p.length > 0);
    const validTargetIndex = validParagraphs.indexOf(targetParagraph.trim());

    if (validTargetIndex !== -1 && msg.evidenceGraph?.payload?.paragraphs) {
       const pData = msg.evidenceGraph.payload.paragraphs.find(p => p.id === validTargetIndex + 1);
       if (pData?.evidence?.media) {
          pData.evidence.media.forEach(img => {
            if (img.score > 0.5) imgIds.add(img.id);
          });
       }
    }
    
    const relevantChunks = (msg.citations || []).filter(c => textIds.has(c.citationNumber));
    const relevantImages = allVisuals.filter(v => v.stableId && imgIds.has(v.stableId));
    
    if (relevantChunks.length === 0 && relevantImages.length === 0) {
      if (clickedItem.imageUrl) return setActiveOverlayImage(clickedItem.imageUrl);
      return setActiveCitation(clickedItem);
    }

    if (clickedItem.imageUrl) {
      setActiveOverlayImage(clickedItem.imageUrl);
    }

    // Pass the combined list of chunks and images to the CitationDrawer
    // We add an `isImage` flag so the drawer knows what to render.
    const combinedEvidence = [
       ...relevantChunks,
       ...relevantImages.map(img => ({
          ...img,
          isImage: true,
          sourceName: img.sourceDocument || 'Image Evidence',
          excerpt: img.caption || 'No caption'
       }))
    ];

    setActiveCitation({
      chunks: combinedEvidence,
      sourceName: 'Paragraph Evidence'
    });
  }, [msg.text, msg.citations, msg.evidenceGraph, allVisuals, setActiveCitation, setActiveOverlayImage]);

  return (
    <>
      <div className={`flex items-start gap-2.5 ${isBot ? '' : 'flex-row-reverse'}`}>
        <div className={`flex flex-col gap-1 max-w-[85%] ${isBot ? '' : 'items-end'}`}>
          <div className="flex flex-col gap-1.5 w-full">
            <div className={`px-4 py-3 rounded-2xl text-[15px] leading-relaxed ${isBot
              ? 'text-primary'
              : 'bg-blue-50 dark:bg-blue-900/20 text-primary rounded-tr-[4px] shadow-none'
              } ${msg.status === 'error' ? 'border border-red-500/40' : ''}`}
              style={isBot ? {} : {}}>

              {isBot && msg.progressEvents && msg.progressEvents.length > 0 && (
                <ThinkingProcess
                  events={msg.progressEvents}
                  isComplete={msg.status !== 'streaming' || msg.text.length > 0}
                />
              )}

              {isBot && citedVisuals && citedVisuals.length > 0 && (
                <EvidenceDeck 
                  media={citedVisuals} 
                  collapsed={true}
                  onMediaClick={(img) => {
                    const url = img.mediaUrl || img.imageUrl || img.url;
                    const isVideo = img.type === 'VIDEO' || img.mediaType === 'VIDEO' || (url && (url.includes('youtube.com') || url.includes('youtu.be') || url.includes('vimeo.com') || url.endsWith('.mp4') || url.endsWith('.webm')));
                    const isAudio = img.type === 'AUDIO' || img.mediaType === 'AUDIO' || (url && (url.endsWith('.mp3') || url.endsWith('.ogg') || url.endsWith('.wav')));
                    if (isVideo || isAudio) {
                      window.open(url, '_blank', 'noopener,noreferrer');
                    } else {
                      setActiveOverlayImage(url);
                    }
                  }} 
                />
              )}

              {isBot
                ? <Streaming
                  text={msg.text}
                  isStreaming={isStreaming}
                  citations={msg.citations}
                  visuals={msg.visuals || []}
                  concepts={msg.concepts}
                  onCitationClick={handleCitationClick}
                  onConceptClick={onConceptClick}
                  isProcessingUpload={isProcessingUpload && !(msg.progressEvents && msg.progressEvents.length > 0)}
                  ingestionStatus={msg.progressEvents && msg.progressEvents.length > 0 ? null : ingestionStatus}
                  pendingFiles={msg.progressEvents && msg.progressEvents.length > 0 ? null : pendingFiles}
                />
                : <p className="whitespace-pre-wrap">{msg.text}</p>
              }

              {((msg.citations && msg.citations.length > 0) || showSuggestBulb) && (() => {
                const grouped = (msg.citations || []).reduce((acc, cite) => {
                  const existing = acc.find(c => c.sourceName === cite.sourceName);
                  if (existing) {
                    existing.count = (existing.count || 1) + 1;
                  } else {
                    acc.push({ ...cite, count: 1 });
                  }
                  return acc;
                }, []);
                return (
                  <div className="mt-3 pt-3" style={{ borderTop: (msg.citations && msg.citations.length > 0) ? '1px solid var(--color-border)' : 'none' }}>
                    <div className="flex flex-wrap items-center gap-2">
                      {grouped.map((group, idx) => (
                        <button
                          key={idx}
                          onClick={() => {
                            if (group.isImage && group.imageUrl) {
                              setActiveOverlayImage(group.imageUrl);
                            } else {
                              setActiveCitation(group);
                            }
                          }}
                          title={group.excerpt}
                          className="flex items-center gap-1.5 px-2.5 py-1.5 rounded-xl border interactive cursor-pointer"
                          style={{ backgroundColor: 'var(--color-bg-subtle)', borderColor: 'var(--color-border)' }}
                        >
                          {group.isImage ? (
                            <svg className="w-3.5 h-3.5 text-blue-500 shrink-0" fill="none" viewBox="0 0 24 24" stroke="currentColor">
                              <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2" d="M4 16l4.586-4.586a2 2 0 012.828 0L16 16m-2-2l1.586-1.586a2 2 0 012.828 0L20 14M14 8h.01M6 20h12a2 2 0 002-2V6a2 2 0 00-2-2H6a2 2 0 00-2 2v12a2 2 0 002 2z" />
                            </svg>
                          ) : (
                            <svg className="w-3.5 h-3.5 text-blue-500 shrink-0" fill="none" viewBox="0 0 24 24" stroke="currentColor">
                              <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2" d="M9 12h6m-6 4h6m2 5H7a2 2 0 01-2-2V5a2 2 0 012-2h5.586a1 1 0 01.707.293l5.414 5.414a1 1 0 01.293.707V19a2 2 0 01-2 2z" />
                            </svg>
                          )}
                          <span className="text-[12px] font-medium truncate max-w-[160px]" style={{ color: 'var(--color-text-primary)' }}>
                            {group.sourceName}
                          </span>
                          {group.count > 1 && (
                            <span className="ml-1 text-[10px] font-bold text-blue-600 dark:text-blue-400 bg-blue-500/10 px-1.5 py-0.5 rounded-md">
                              ×{group.count}
                            </span>
                          )}
                        </button>
                      ))}

                      {showSuggestBulb && (
                        <button
                          onClick={onSuggestQuestions}
                          disabled={isGeneratingQuestions}
                          className="flex items-center gap-1.5 px-3 py-1.5 rounded-xl border text-[12px] font-medium interactive cursor-pointer transition-all hover:border-blue-500/50 hover:text-blue-500 hover:shadow-sm"
                          style={{ backgroundColor: 'var(--color-bg-subtle)', borderColor: 'var(--color-border)', color: 'var(--color-text-primary)' }}
                        >
                          {isGeneratingQuestions ? (
                            <svg className="w-3.5 h-3.5 animate-spin text-blue-500" xmlns="http://www.w3.org/2000/svg" fill="none" viewBox="0 0 24 24"><circle className="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" strokeWidth="4"></circle><path className="opacity-75" fill="currentColor" d="M4 12a8 8 0 018-8V0C5.373 0 0 5.373 0 12h4zm2 5.291A7.962 7.962 0 014 12H0c0 3.042 1.135 5.824 3 7.938l3-2.647z"></path></svg>
                          ) : (
                            <svg className="w-3.5 h-3.5 text-blue-500" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth="2"><path strokeLinecap="round" strokeLinejoin="round" d="M9.663 17h4.673M12 3v1m6.364 1.636l-.707.707M21 12h-1M4 12H3m3.343-5.657l-.707-.707m2.828 9.9a5 5 0 117.072 0l-.548.547A3.374 3.374 0 0014 18.469V19a2 2 0 11-4 0v-.531c0-.895-.356-1.754-.988-2.386l-.548-.547z" /></svg>
                          )}
                          Suggest Follow-up Questions
                        </button>
                      )}
                    </div>
                  </div>
                );
              })()}
            </div>



            {msg.status === 'error' && (
              <div className="mt-2 flex flex-col items-start gap-2">
                <span className="text-[12px] text-red-500 font-medium flex items-center gap-1.5 opacity-90">
                  <svg className="w-4 h-4" fill="none" viewBox="0 0 24 24" stroke="currentColor">
                    <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2.5" d="M12 8v4m0 4h.01M21 12a9 9 0 11-18 0 9 9 0 0118 0z" />
                  </svg>
                  Something went wrong.
                </span>
              </div>
            )}

            {msg.status === 'cancelled' && (
              <div className="mt-2 flex flex-col items-start gap-2">
                <span className="text-[12px] font-medium flex items-center gap-1.5 opacity-90" style={{ color: 'var(--color-text-secondary)' }}>
                  <svg className="w-4 h-4" fill="currentColor" viewBox="0 0 24 24">
                    <rect x="6" y="6" width="12" height="12" rx="2" />
                  </svg>
                  Generation stopped.
                </span>

                {/* If ingestion is still happening, show it underneath */}
                {msg.ingestionStatus && Object.keys(msg.ingestionStatus).length > 0 && (
                  <div className="mt-1 text-[12px] font-medium flex items-center gap-1.5 text-blue-500">
                    <span>📚</span>
                    Preparing {Object.keys(msg.ingestionStatus).length} document(s) in the background...
                  </div>
                )}
              </div>
            )}
          </div>
        </div>
      </div>

      {activeOverlayImage && (
        <div
          className="fixed inset-0 z-[100] bg-black/80 flex items-center justify-center p-4 cursor-pointer"
          onClick={() => setActiveOverlayImage(null)}
        >
          <img
            src={activeOverlayImage.startsWith('http') || activeOverlayImage.startsWith('data:') ? activeOverlayImage : `${import.meta.env.VITE_API_URL || 'http://localhost:8080'}${activeOverlayImage}`}
            alt="Enlarged view"
            className="max-w-full max-h-full object-contain rounded-md shadow-2xl cursor-default"
            onClick={(e) => e.stopPropagation()}
          />
          <button
            className="absolute top-4 right-4 text-white hover:text-gray-300 p-2 bg-black/50 rounded-full"
            onClick={() => setActiveOverlayImage(null)}
          >
            <svg className="w-5 h-5" fill="none" viewBox="0 0 24 24" stroke="currentColor" strokeWidth="2.5">
              <path strokeLinecap="round" strokeLinejoin="round" d="M6 18L18 6M6 6l12 12" />
            </svg>
          </button>
        </div>
      )}
    </>
  );
}, (prevProps, nextProps) => {
  // If either was or is streaming, re-render
  if (prevProps.isStreaming || nextProps.isStreaming) return false;

  // Custom deep comparison for properties that change
  return (
    prevProps.msg.id === nextProps.msg.id &&
    prevProps.msg.text === nextProps.msg.text &&
    prevProps.msg.status === nextProps.msg.status &&
    // Strict equality check on arrays rather than length, so we catch 
    // content/confidence updates even if the array length stays the same.
    prevProps.msg.progressEvents === nextProps.msg.progressEvents &&
    prevProps.msg.citations === nextProps.msg.citations &&
    prevProps.msg.visuals === nextProps.msg.visuals &&
    prevProps.isGeneratingQuestions === nextProps.isGeneratingQuestions &&
    prevProps.showSuggestBulb === nextProps.showSuggestBulb
  );
});

export default ChatMessage;
