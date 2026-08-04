import React, { useState, useRef, useEffect } from 'react';

export default function MediaCitation({ media, onImageClick }) {
  const [showPopover, setShowPopover] = useState(false);
  const chipRef = useRef(null);
  const [popoverPos, setPopoverPos] = useState({ top: 0, left: 0 });

  const handleShowPopover = () => {
    if (chipRef.current) {
      const rect = chipRef.current.getBoundingClientRect();
      setPopoverPos({
        top: rect.bottom + 8,
        left: rect.left
      });
    }
    setShowPopover(true);
  };

  if (!media) return null;

  const rawUrl = media.mediaUrl || media.imageUrl || media.url;
  
  // Determine media type
  let mediaType = 'IMAGE';
  if (media.mediaType === 'VIDEO' || media.type === 'VIDEO' || (rawUrl && (rawUrl.includes('youtube.com') || rawUrl.includes('youtu.be') || rawUrl.includes('vimeo.com') || rawUrl.endsWith('.mp4') || rawUrl.endsWith('.webm')))) {
    mediaType = 'VIDEO';
  } else if (media.mediaType === 'AUDIO' || media.type === 'AUDIO' || (rawUrl && (rawUrl.endsWith('.mp3') || rawUrl.endsWith('.ogg') || rawUrl.endsWith('.wav')))) {
    mediaType = 'AUDIO';
  } else if (media.type === 'UNKNOWN') {
    mediaType = 'UNKNOWN';
  }

  // Generate prefix and label
  const idNumber = media.stableId ? media.stableId.replace(/^[A-Z]+_/i, '') : '00';
  let prefix = 'MED';
  let icon = (
    <svg className="w-3 h-3 opacity-80" fill="none" viewBox="0 0 24 24" stroke="currentColor">
      <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2.5" d="M13.828 10.172a4 4 0 00-5.656 0l-4 4a4 4 0 105.656 5.656l1.102-1.101m-.758-4.899a4 4 0 005.656 0l4-4a4 4 0 00-5.656-5.656l-1.1 1.1" />
    </svg>
  );
  let ariaType = 'media';
  
  if (mediaType === 'IMAGE') {
    prefix = 'IMG';
    icon = (
      <svg className="w-3 h-3 opacity-80" fill="none" viewBox="0 0 24 24" stroke="currentColor">
        <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2.5" d="M4 16l4.586-4.586a2 2 0 012.828 0L16 16m-2-2l1.586-1.586a2 2 0 012.828 0L20 14M14 8h.01M6 20h12a2 2 0 002-2V6a2 2 0 00-2-2H6a2 2 0 00-2 2v12a2 2 0 002 2z" />
      </svg>
    );
    ariaType = 'image';
  } else if (mediaType === 'VIDEO') {
    prefix = 'VID';
    icon = (
      <svg className="w-3 h-3 opacity-80" fill="none" viewBox="0 0 24 24" stroke="currentColor">
        <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2.5" d="M14.752 11.168l-3.197-2.132A1 1 0 0010 9.87v4.263a1 1 0 001.555.832l3.197-2.132a1 1 0 000-1.664z" />
        <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2.5" d="M21 12a9 9 0 11-18 0 9 9 0 0118 0z" />
      </svg>
    );
    ariaType = 'video';
  } else if (mediaType === 'AUDIO') {
    prefix = 'AUD';
    icon = (
      <svg className="w-3 h-3 opacity-80" fill="none" viewBox="0 0 24 24" stroke="currentColor">
        <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2.5" d="M9 19V6l12-3v13M9 19c0 1.105-1.343 2-3 2s-3-.895-3-2 1.343-2 3-2 3 .895 3 2zm12-3c0 1.105-1.343 2-3 2s-3-.895-3-2 1.343-2 3-2 3 .895 3 2zM9 10l12-3" />
      </svg>
    );
    ariaType = 'audio';
  }

  const label = `${prefix} ${idNumber}`;
  const ariaLabel = `Open supporting ${ariaType}: ${media.caption || media.sourceDocument || 'Untitled'}`;

  const handleClick = (e) => {
    e.preventDefault();
    e.stopPropagation();
    if (mediaType === 'IMAGE') {
      if (onImageClick) onImageClick(media);
    } else {
      if (rawUrl) window.open(rawUrl, '_blank', 'noopener,noreferrer');
    }
  };

  const handleKeyDown = (e) => {
    if (e.key === 'Enter' || e.key === ' ') {
      e.preventDefault();
      handleClick(e);
    }
  };

  return (
    <span className="relative inline-flex items-center align-baseline">
      <button
        ref={chipRef}
        type="button"
        onClick={handleClick}
        onKeyDown={handleKeyDown}
        onMouseEnter={handleShowPopover}
        onMouseLeave={() => setShowPopover(false)}
        onFocus={handleShowPopover}
        onBlur={() => setShowPopover(false)}
        aria-label={ariaLabel}
        className="inline-flex items-center justify-center gap-1 bg-purple-500/15 hover:bg-purple-500/25 text-purple-600 dark:text-purple-400 text-[11px] font-bold px-2 py-0.5 rounded-md mx-1 transition-all cursor-pointer shadow-sm border border-purple-500/20 hover:scale-105"
        style={{ fontFamily: 'monospace' }}
      >
        <span className="text-[12px] leading-none select-none">{icon}</span>
        <span>{label}</span>
      </button>

      {showPopover && (
        <div 
          className="fixed z-[9999] bg-white dark:bg-gray-800 border border-gray-200 dark:border-gray-700 shadow-xl rounded-lg p-2 w-64 text-left font-sans text-sm pointer-events-none animate-in fade-in slide-in-from-bottom-2 duration-200 ease-out"
          style={{
            top: popoverPos.top,
            left: popoverPos.left,
          }}
        >
          {mediaType !== 'UNKNOWN' && (
            <div className="w-full h-32 bg-gray-100 dark:bg-gray-900 rounded-[4px] mb-2 overflow-hidden relative flex items-center justify-center">
              {mediaType === 'AUDIO' ? (
                <div className="w-full h-full bg-blue-100 dark:bg-blue-900/40 flex items-center justify-center">
                  <svg className="w-10 h-10 text-blue-500 dark:text-blue-400 opacity-80" fill="currentColor" viewBox="0 0 24 24"><path d="M12 3v10.55c-.59-.34-1.27-.55-2-.55-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4V7h4V3h-6z"/></svg>
                </div>
              ) : (media.thumbnailUrl || rawUrl) ? (
                <img 
                  src={media.thumbnailUrl || rawUrl} 
                  alt="preview" 
                  className="w-full h-full object-cover"
                />
              ) : (
                <span className="text-gray-400 text-xs">No preview available</span>
              )}
              {mediaType === 'VIDEO' && (
                <div className="absolute inset-0 flex items-center justify-center bg-black/40">
                  <svg className="w-8 h-8 text-white opacity-90" fill="currentColor" viewBox="0 0 24 24"><path d="M8 5v14l11-7z"/></svg>
                </div>
              )}
            </div>
          )}
          <div className="font-medium text-gray-900 dark:text-gray-100 line-clamp-2 leading-snug">
            {(media.caption || 'No description available').replace(/^Image\b/i, mediaType === 'AUDIO' ? 'Audio' : mediaType === 'VIDEO' ? 'Video' : 'Image').replace(/\bimage\b/i, mediaType === 'AUDIO' ? 'audio' : mediaType === 'VIDEO' ? 'video' : 'image')}
          </div>
          {media.sourceDocument && (
            <div className="text-[11px] text-gray-500 dark:text-gray-400 mt-1 truncate">
              Source: {media.sourceDocument}
            </div>
          )}
        </div>
      )}
    </span>
  );
}
