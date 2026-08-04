import { useState, useCallback } from "react";

/**
 * EvidenceDeck — stacked folder UI for DocuMind extracted media (images/videos/audio).
 *
 * Props:
 *   media  — array of { semanticId, mediaUrl, thumbnailUrl, caption, sourceDocument, mediaType }
 *   onMediaClick — callback to open the citation drawer for media
 */
export default function EvidenceDeck({ media = [], onMediaClick, collapsed = false }) {
  const [isExpanded, setIsExpanded] = useState(!collapsed);

  const expand = useCallback(() => setIsExpanded(true), []);
  const collapse = useCallback((e) => {
    e.stopPropagation();
    setIsExpanded(false);
  }, []);

  if (media.length === 0) return null;

  return (
    <div className="mb-3 font-sans w-full">
      {isExpanded ? (
        <ExpandedGrid
          media={media}
          onCollapse={collapse}
          onMediaClick={onMediaClick}
        />
      ) : (
        <div className="flex items-center justify-start mt-1">
          <FolderDeck
            media={media}
            onExpand={expand}
            onKeyDown={(e) => {
              if (e.key === "Enter" || e.key === " ") {
                e.preventDefault();
                expand();
              }
            }}
          />
        </div>
      )}
    </div>
  );
}

function FolderDeck({ media, onExpand, onKeyDown }) {
  // Show up to 4 items fanning out
  const visibleCards = media.slice(0, 4);

  const getFanStyle = (index, total) => {
    const count = Math.min(total, 4);
    let rotate = 0;
    let translateY = 0;
    let translateX = 0;

    if (count === 1) {
      rotate = 0;
    } else if (count === 2) {
      rotate = index === 0 ? -8 : 8;
      translateX = index === 0 ? -6 : 6;
      translateY = -2;
    } else if (count === 3) {
      rotate = index === 0 ? -12 : index === 1 ? 0 : 12;
      translateX = index === 0 ? -10 : index === 1 ? 0 : 10;
      translateY = index === 1 ? 0 : -4;
    } else {
      if (index === 0) { rotate = -15; translateX = -14; translateY = -6; }
      else if (index === 1) { rotate = -5; translateX = -5; translateY = -2; }
      else if (index === 2) { rotate = 5; translateX = 5; translateY = -2; }
      else { rotate = 15; translateX = 14; translateY = -6; }
    }

    return {
      transform: `translateX(${translateX}px) translateY(${translateY}px) rotate(${rotate}deg)`,
      zIndex: 10 + index,
    };
  };

  const renderThumbnail = (item) => {
    const isVideo = item.mediaType === 'VIDEO' || item.type === 'VIDEO' || (item.imageUrl && (item.imageUrl.includes('youtube.com') || item.imageUrl.includes('youtu.be') || item.imageUrl.includes('vimeo.com') || item.imageUrl.endsWith('.mp4') || item.imageUrl.endsWith('.webm')));
    if (isVideo) {
      if (item.thumbnailUrl) {
         return (
            <div className="relative w-full h-full bg-gray-800 flex items-center justify-center rounded-[2px] overflow-hidden">
               <svg className="w-6 h-6 text-white opacity-70 absolute z-0" fill="currentColor" viewBox="0 0 24 24"><path d="M8 5v14l11-7z"/></svg>
               <img 
                 src={item.thumbnailUrl} 
                 alt={item.caption || 'Video'} 
                 className="w-full h-full object-cover relative z-10" 
                 onError={(e) => { e.currentTarget.style.display = 'none'; }}
               />
               <div className="absolute inset-0 flex items-center justify-center text-white bg-black/40 rounded-[2px] z-20 pointer-events-none">
                  <svg className="w-6 h-6 opacity-90" fill="currentColor" viewBox="0 0 24 24"><path d="M8 5v14l11-7z"/></svg>
               </div>
            </div>
         );
      }
      return (
        <div className="w-full h-full bg-gray-800 flex items-center justify-center rounded-[2px]">
          <svg className="w-6 h-6 text-white opacity-70" fill="currentColor" viewBox="0 0 24 24"><path d="M8 5v14l11-7z"/></svg>
        </div>
      );
    }
    const isAudio = item.mediaType === 'AUDIO' || item.type === 'AUDIO' || (item.imageUrl && (item.imageUrl.endsWith('.mp3') || item.imageUrl.endsWith('.ogg') || item.imageUrl.endsWith('.wav')));
    if (isAudio) {
      return (
        <div className="w-full h-full bg-blue-100 flex items-center justify-center rounded-[2px]">
          <svg className="w-6 h-6 text-blue-500 opacity-70" fill="currentColor" viewBox="0 0 24 24"><path d="M12 3v10.55c-.59-.34-1.27-.55-2-.55-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4V7h4V3h-6z"/></svg>
        </div>
      );
    }
    return (
      <div className="relative w-full h-full bg-gray-100 flex items-center justify-center rounded-[2px] overflow-hidden">
        <svg className="w-6 h-6 text-gray-400 absolute" fill="none" viewBox="0 0 24 24" stroke="currentColor">
          <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="1.5" d="M4 16l4.586-4.586a2 2 0 012.828 0L16 16m-2-2l1.586-1.586a2 2 0 012.828 0L20 14M14 8h.01M6 20h12a2 2 0 002-2V6a2 2 0 00-2-2H6a2 2 0 00-2 2v12a2 2 0 002 2z" />
        </svg>
        <img 
          src={item.thumbnailUrl || item.imageUrl || item.mediaUrl} 
          alt={item.caption || 'Media'} 
          className="w-full h-full object-cover relative z-10" 
          onError={(e) => { e.currentTarget.style.display = 'none'; }} 
        />
      </div>
    );
  };

  return (
    <div className="inline-flex flex-col items-center group">
      <div
        className="relative w-[130px] h-[95px] cursor-pointer outline-none transition-transform duration-150 ease-out hover:scale-105 active:scale-95"
        role="button"
        tabIndex={0}
        aria-label={`Expand ${media.length} extracted media item${media.length !== 1 ? "s" : ""}`}
        onClick={onExpand}
        onKeyDown={onKeyDown}
      >
        {/* Folder Back */}
        <div className="absolute bottom-0 left-0 w-full h-[70px] bg-[#eab308] dark:bg-[#E59F17] rounded-lg rounded-tl-none shadow-sm z-0">
          {/* Folder Tab */}
          <div className="absolute -top-[14px] left-0 w-[55px] h-[15px] bg-[#eab308] dark:bg-[#E59F17] rounded-t-[6px]"></div>
        </div>

        {/* Fanned Media */}
        <div className="absolute bottom-[20px] left-0 w-full h-[65px] flex justify-center items-end z-10">
          {visibleCards.map((item, idx) => (
            <div
              key={item.semanticId}
              className="absolute w-[80px] h-[55px] bg-white rounded-[4px] p-[2px] shadow-sm border border-gray-200 origin-bottom transition-transform duration-300 overflow-hidden"
              style={getFanStyle(idx, visibleCards.length)}
            >
              {renderThumbnail(item)}
            </div>
          ))}
        </div>

        {/* Folder Front */}
        <div className="absolute bottom-0 left-0 w-full h-[45px] bg-[#facc15] dark:bg-[#FFB11A] rounded-lg shadow-[0_-2px_6px_rgba(0,0,0,0.12)] z-20 origin-bottom transition-transform duration-200"></div>

        {/* Badge */}
        {media.length > 0 && (
          <div className="absolute -top-3 -right-2 bg-blue-500 text-white text-[12px] font-bold w-[24px] h-[24px] rounded-full flex items-center justify-center z-30 shadow-md border-2 border-white dark:border-[#0F0F0F] box-content">
            {media.length}
          </div>
        )}
      </div>

      <p className="text-[12px] text-gray-500 flex items-center gap-1 select-none m-0 pt-2 font-medium">
        Click to view
      </p>
    </div>
  );
}

/* ─── Expanded state ─────────────────────────────────────────────────────────── */

function ExpandedGrid({ media, onCollapse, onMediaClick }) {
  
  const renderItem = (item) => {
    // Backend sends 'imageUrl', some paths send 'mediaUrl' — normalise here
    const url = item.mediaUrl || item.imageUrl;
    const isVideo = item.mediaType === 'VIDEO' || item.type === 'VIDEO' || (url && (url.includes('youtube.com') || url.includes('youtu.be') || url.includes('vimeo.com') || url.endsWith('.mp4') || url.endsWith('.webm')));
    if (isVideo) {
      if (item.thumbnailUrl) {
         return (
            <div className="relative w-full h-full bg-gray-800 flex flex-col items-center justify-center overflow-hidden group-hover:scale-105 transition-transform duration-300">
               <svg className="w-8 h-8 text-white opacity-70 absolute z-0" fill="currentColor" viewBox="0 0 24 24"><path d="M8 5v14l11-7z"/></svg>
               <img 
                 src={item.thumbnailUrl} 
                 alt={item.caption || 'Video'} 
                 className="w-full h-full object-cover relative z-10"
                 onError={(e) => { e.currentTarget.style.display = 'none'; }}
               />
               <div className="absolute inset-0 flex flex-col items-center justify-center text-white bg-black/40 z-20 pointer-events-none">
                  <svg className="w-8 h-8 opacity-90 mb-1" fill="currentColor" viewBox="0 0 24 24"><path d="M8 5v14l11-7z"/></svg>
               </div>
            </div>
         );
      }
      return (
        <div className="w-full h-full bg-gray-800 flex flex-col items-center justify-center text-white relative group-hover:scale-105 transition-transform duration-300">
           <svg className="w-8 h-8 opacity-80 mb-1" fill="currentColor" viewBox="0 0 24 24"><path d="M8 5v14l11-7z"/></svg>
           <span className="text-[10px] uppercase font-bold opacity-70">Video</span>
        </div>
      );
    }
    const isAudio = item.mediaType === 'AUDIO' || item.type === 'AUDIO' || (url && (url.endsWith('.mp3') || url.endsWith('.ogg') || url.endsWith('.wav')));
    if (isAudio) {
      return (
        <div className="w-full h-full bg-blue-100 flex flex-col items-center justify-center text-blue-600 relative group-hover:scale-105 transition-transform duration-300">
           <svg className="w-8 h-8 opacity-80 mb-1" fill="currentColor" viewBox="0 0 24 24"><path d="M12 3v10.55c-.59-.34-1.27-.55-2-.55-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4V7h4V3h-6z"/></svg>
           <span className="text-[10px] uppercase font-bold opacity-70">Audio</span>
        </div>
      );
    }
    return (
      <div className="relative w-full h-full bg-gray-100 flex items-center justify-center overflow-hidden group-hover:scale-105 transition-transform duration-300">
        <svg className="w-8 h-8 text-gray-400 absolute" fill="none" viewBox="0 0 24 24" stroke="currentColor">
          <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="1.5" d="M4 16l4.586-4.586a2 2 0 012.828 0L16 16m-2-2l1.586-1.586a2 2 0 012.828 0L20 14M14 8h.01M6 20h12a2 2 0 002-2V6a2 2 0 00-2-2H6a2 2 0 00-2 2v12a2 2 0 002 2z" />
        </svg>
        <img
          src={item.thumbnailUrl || url}
          alt={item.caption || 'Visual'}
          className="w-full h-full object-cover relative z-10"
          onError={(e) => { e.currentTarget.style.display = 'none'; }}
        />
      </div>
    );
  };

  return (
    <div className="flex flex-col items-start animate-in fade-in slide-in-from-bottom-1 duration-200 mt-1">
      <div className="flex flex-wrap gap-3">
        {media.map((item) => {
          const url = item.mediaUrl || item.imageUrl;
          return (
            <div
              key={item.semanticId}
              className="group relative w-32 h-24 rounded-lg overflow-hidden border border-gray-200 shadow-sm cursor-pointer hover:shadow-md transition-shadow bg-gray-100 flex-shrink-0"
              onClick={() => onMediaClick?.(item)}
              title={item.caption || item.sourceDocument || 'Supporting Visual'}
            >
              {renderItem(item)}
              <div className="absolute inset-0 bg-black/0 group-hover:bg-black/10 transition-colors" />
              {/* External link icon — opens original source in new tab */}
              {url && (
                <button
                  type="button"
                  className="absolute top-1 right-1 z-30 bg-black/60 hover:bg-black/90 text-white rounded-md p-[3px] opacity-0 group-hover:opacity-100 transition-opacity duration-150"
                  title="Open original source"
                  onClick={(e) => {
                    e.stopPropagation();
                    window.open(url, '_blank', 'noopener,noreferrer');
                  }}
                >
                  <svg width="11" height="11" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round">
                    <path d="M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6" />
                    <polyline points="15 3 21 3 21 9" />
                    <line x1="10" y1="14" x2="21" y2="3" />
                  </svg>
                </button>
              )}
            </div>
          );
        })}
      </div>

      <button
        className="inline-flex items-center gap-1 text-[12px] font-medium text-gray-500 hover:text-gray-700 bg-gray-100 hover:bg-gray-200 rounded-md px-2.5 py-1.5 mt-3 cursor-pointer transition-colors duration-150 focus-visible:outline focus-visible:outline-2 focus-visible:outline-blue-500"
        onClick={onCollapse}
        aria-label="Collapse media deck"
      >
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
          <polyline points="18 15 12 9 6 15" />
        </svg>
        Collapse Media
      </button>
    </div>
  );
}
