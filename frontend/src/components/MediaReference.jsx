import React from 'react';
import MediaCitation from './MediaCitation';

export default function MediaReference({ id, visuals, onImageClick }) {
  const media = visuals?.find(v => v.stableId === id);
  
  if (!media) {
    // Fallback if media isn't found in visuals array
    return (
      <span className="inline-flex items-center justify-center bg-gray-500/10 text-gray-500 text-[10px] font-bold px-1.5 py-0.5 rounded-md mx-1 align-super border border-gray-500/20">
        <svg className="w-3 h-3 mr-0.5 opacity-70" fill="none" viewBox="0 0 24 24" stroke="currentColor">
          <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2.5" d="M4 16l4.586-4.586a2 2 0 012.828 0L16 16m-2-2l1.586-1.586a2 2 0 012.828 0L20 14M14 8h.01M6 20h12a2 2 0 002-2V6a2 2 0 00-2-2H6a2 2 0 00-2 2v12a2 2 0 002 2z" />
        </svg>
        {id.replace(/^[A-Z]+_/i, '')}
      </span>
    );
  }

  return <MediaCitation media={media} onImageClick={onImageClick} />;
}
