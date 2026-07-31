import { useState, useCallback } from "react";

/**
 * ImageDeck — stacked folder UI for DocuMind extracted images/charts.
 *
 * Props:
 *   images  — array of { semanticId, imageUrl, thumbnailUrl, caption, sourceDocument }
 *   onImageClick — callback to open the citation drawer for an image
 */
export default function ImageDeck({ images = [], onImageClick }) {
  const [isExpanded, setIsExpanded] = useState(false);

  const expand = useCallback(() => setIsExpanded(true), []);
  const collapse = useCallback((e) => {
    e.stopPropagation();
    setIsExpanded(false);
  }, []);

  const handleStackKeyDown = useCallback((e) => {
    if (e.key === "Enter" || e.key === " ") {
      e.preventDefault();
      setIsExpanded(true);
    }
  }, []);

  if (images.length === 0) return null;

  return (
    <div className="mt-3 mb-1 font-sans">
      <div className="text-xs font-semibold text-gray-500 uppercase tracking-wider mb-3">
        Supporting Visual Evidence ({images.length})
      </div>
      {isExpanded ? (
        <ExpandedGrid
          images={images}
          onCollapse={collapse}
          onImageClick={onImageClick}
        />
      ) : (
        <FolderDeck
          images={images}
          onExpand={expand}
          onKeyDown={handleStackKeyDown}
        />
      )}
    </div>
  );
}

function FolderDeck({ images, onExpand, onKeyDown }) {
  // Show up to 4 images fanning out
  const visibleCards = images.slice(0, 4);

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

  return (
    <div className="inline-flex flex-col items-center group">
      <div
        className="relative w-[130px] h-[95px] cursor-pointer outline-none transition-transform duration-150 ease-out hover:scale-105 active:scale-95"
        role="button"
        tabIndex={0}
        aria-label={`Expand ${images.length} extracted image${images.length !== 1 ? "s" : ""}`}
        onClick={onExpand}
        onKeyDown={onKeyDown}
      >
        {/* Folder Back */}
        <div className="absolute bottom-0 left-0 w-full h-[70px] bg-[#eab308] dark:bg-[#E59F17] rounded-lg rounded-tl-none shadow-sm z-0">
          {/* Folder Tab */}
          <div className="absolute -top-[14px] left-0 w-[55px] h-[15px] bg-[#eab308] dark:bg-[#E59F17] rounded-t-[6px]"></div>
        </div>

        {/* Fanned Images */}
        <div className="absolute bottom-[20px] left-0 w-full h-[65px] flex justify-center items-end z-10">
          {visibleCards.map((img, idx) => (
            <div
              key={img.semanticId}
              className="absolute w-[80px] h-[55px] bg-white rounded-[4px] p-[2px] shadow-sm border border-gray-200 origin-bottom transition-transform duration-300"
              style={getFanStyle(idx, visibleCards.length)}
            >
              <img src={img.thumbnailUrl || img.imageUrl} alt={img.caption || 'Image'} className="w-full h-full object-cover rounded-[2px]" />
            </div>
          ))}
        </div>

        {/* Folder Front */}
        <div className="absolute bottom-0 left-0 w-full h-[45px] bg-[#facc15] dark:bg-[#FFB11A] rounded-lg shadow-[0_-2px_6px_rgba(0,0,0,0.12)] z-20 origin-bottom transition-transform duration-200"></div>

        {/* Badge */}
        {images.length > 0 && (
          <div className="absolute -top-3 -right-2 bg-blue-500 text-white text-[12px] font-bold w-[24px] h-[24px] rounded-full flex items-center justify-center z-30 shadow-md border-2 border-white dark:border-[#0F0F0F] box-content">
            {images.length}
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

function ExpandedGrid({ images, onCollapse, onImageClick }) {
  return (
    <div className="flex flex-col items-start animate-in fade-in slide-in-from-bottom-1 duration-200 mt-1">
      <div className="flex flex-wrap gap-3">
        {images.map((img) => (
          <div
            key={img.semanticId}
            className="group relative w-32 h-24 rounded-lg overflow-hidden border border-gray-200 shadow-sm cursor-pointer hover:shadow-md transition-shadow bg-gray-100 flex-shrink-0"
            onClick={() => onImageClick?.(img)}
            title={img.caption || img.sourceDocument || 'Supporting Visual'}
          >
            <img
              src={img.thumbnailUrl || img.imageUrl}
              alt={img.caption || 'Visual'}
              className="w-full h-full object-cover group-hover:scale-105 transition-transform duration-300"
            />
            <div className="absolute inset-0 bg-black/0 group-hover:bg-black/10 transition-colors" />
          </div>
        ))}
      </div>

      <button
        className="inline-flex items-center gap-1 text-[12px] font-medium text-gray-500 hover:text-gray-700 bg-gray-100 hover:bg-gray-200 rounded-md px-2.5 py-1.5 mt-3 cursor-pointer transition-colors duration-150 focus-visible:outline focus-visible:outline-2 focus-visible:outline-blue-500"
        onClick={onCollapse}
        aria-label="Collapse image deck"
      >
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
          <polyline points="18 15 12 9 6 15" />
        </svg>
        Collapse Images
      </button>
    </div>
  );
}
