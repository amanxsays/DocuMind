import { useState, useEffect } from 'react';
import { Document, Page, pdfjs } from 'react-pdf';
import 'react-pdf/dist/Page/AnnotationLayer.css';
import 'react-pdf/dist/Page/TextLayer.css';
import AccentureLoader from './AccentureLoader';
import { useTheme } from '../context/ThemeContext.jsx';

import workerUrl from 'pdfjs-dist/build/pdf.worker.min.mjs?url';

// Set up worker
pdfjs.GlobalWorkerOptions.workerSrc = workerUrl;

export default function PdfViewerModal({ url, boundingBoxes, targetPage, onClose }) {
  const [numPages, setNumPages] = useState(null);
  const [pageNumber, setPageNumber] = useState(targetPage || 1);
  const [scale, setScale] = useState(0.5);
  const [pageReady, setPageReady] = useState(false);
  const { theme } = useTheme();

  useEffect(() => {
    if (targetPage) setPageNumber(targetPage);
  }, [targetPage]);

  // Reset page-ready state when navigating to a new page
  useEffect(() => {
    setPageReady(false);
  }, [pageNumber]);

  // Removed background scrolling lock as this is now rendered within the drawer

  function onDocumentLoadSuccess({ numPages }) {
    setNumPages(numPages);
  }

  function onPageRenderSuccess() {
    setPageReady(true);
  }

  // Calculate overlay dimensions based on the scale and bounding box coordinates
  // Note: PDF coordinates are usually from bottom-left, but react-pdf page might be top-left depending on the stripper logic.
  // Assuming our stripper gives top-left coordinates relative to page cropbox.
  const renderHighlights = () => {    
    if (!boundingBoxes || boundingBoxes.length === 0) return null;
    
    const boxesForPage = boundingBoxes.filter(box => box.page === pageNumber);    
    
      return boxesForPage.map((box, idx) => (
        <div
          key={idx}
          className={`absolute rounded-[3px] shadow-sm ${theme === 'dark' ? 'bg-cyan-400/30 border-[1.5px] border-cyan-400/80' : 'bg-yellow-300/40 border-[1.5px] border-yellow-400/80'}`}
          style={{
            left: `${box.x * scale}px`,
            top: `${box.y * scale}px`,
            width: `${box.width * scale}px`,
            height: `${box.height * scale}px`,
            pointerEvents: 'none', // Allow clicking through
            zIndex: 10
          }}
        />
      ));
  };

  return (
    <div className="absolute inset-0 z-[100] flex flex-col bg-gray-900 overflow-hidden">
      <div className="flex flex-col w-full h-full overflow-hidden">
        
        {/* Header */}
        <div className="flex flex-col sm:flex-row items-center justify-between px-2 sm:px-4 py-2 sm:py-3 bg-gray-800 border-b border-gray-700 shrink-0 gap-2 sm:gap-0 relative">
          
          {/* Mobile Back Button */}
          <button onClick={onClose} className="sm:hidden absolute top-1.5 left-1.5 p-1.5 hover:bg-gray-700 rounded-lg text-gray-400 hover:text-white transition-colors z-10">
            <svg className="w-5 h-5" fill="none" viewBox="0 0 24 24" stroke="currentColor"><path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2.5} d="M10 19l-7-7m0 0l7-7m-7 7h18" /></svg>
          </button>

          <div className="flex items-center w-full sm:w-auto justify-center sm:justify-start gap-3">
            {/* Desktop Back Button */}
            <button onClick={onClose} title="Back to Sources" className="hidden sm:flex items-center gap-1.5 px-2 py-1 hover:bg-gray-700 rounded-md text-gray-400 hover:text-white transition-colors text-sm font-medium">
              <svg className="w-4 h-4" fill="none" viewBox="0 0 24 24" stroke="currentColor"><path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2.5} d="M10 19l-7-7m0 0l7-7m-7 7h18" /></svg>
              Back
            </button>
            <h3 className="text-white font-bold text-sm hidden sm:block border-l border-gray-600 pl-3">Source Document Viewer</h3>
          </div>

          <div className="flex items-center gap-2 sm:gap-4 w-full sm:w-auto justify-center">
            
            {/* Page Controls */}
            <div className="flex items-center gap-1 sm:gap-2 bg-gray-900 rounded-md px-1 sm:px-2 py-1">
              <button 
                onClick={() => { setPageReady(false); setPageNumber(p => Math.max(1, p - 1)); }}
                disabled={pageNumber <= 1}
                className="p-1 rounded text-gray-400 hover:text-white hover:bg-gray-700 disabled:opacity-50 disabled:hover:bg-transparent transition-colors"
              >
                <svg className="w-4 h-4" fill="none" viewBox="0 0 24 24" stroke="currentColor"><path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M15 19l-7-7 7-7" /></svg>
              </button>
              <span className="text-[11px] sm:text-xs text-gray-300 font-medium w-14 sm:w-16 text-center">
                Page {pageNumber} of {numPages || '--'}
              </span>
              <button 
                onClick={() => { setPageReady(false); setPageNumber(p => Math.min(numPages || p, p + 1)); }}
                disabled={pageNumber >= (numPages || 1)}
                className="p-1 rounded text-gray-400 hover:text-white hover:bg-gray-700 disabled:opacity-50 disabled:hover:bg-transparent transition-colors"
              >
                <svg className="w-4 h-4" fill="none" viewBox="0 0 24 24" stroke="currentColor"><path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M9 5l7 7-7 7" /></svg>
              </button>
            </div>

            {/* Zoom Controls */}
            <div className="flex items-center gap-1 sm:gap-2 bg-gray-900 rounded-md px-1 sm:px-2 py-1">
              <button onClick={() => setScale(s => Math.max(0.5, s - 0.2))} className="p-1 rounded text-gray-400 hover:text-white hover:bg-gray-700 transition-colors">
                <svg className="w-4 h-4" fill="none" viewBox="0 0 24 24" stroke="currentColor"><path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M20 12H4" /></svg>
              </button>
              <span className="text-[11px] sm:text-xs text-gray-300 font-medium w-10 sm:w-12 text-center">{Math.round(scale * 100)}%</span>
              <button onClick={() => setScale(s => Math.min(3.0, s + 0.2))} className="p-1 rounded text-gray-400 hover:text-white hover:bg-gray-700 transition-colors">
                <svg className="w-4 h-4" fill="none" viewBox="0 0 24 24" stroke="currentColor"><path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M12 4v16m8-8H4" /></svg>
              </button>
            </div>

          </div>
        </div>

        {/* Viewer Body */}
        <div className="flex-1 overflow-auto bg-gray-950 p-0 sm:p-6 custom-scrollbar">
          
          {/* Loader overlay — shown until the page has fully rendered */}
          {!pageReady && (
            <div className="absolute inset-0 z-20 flex items-center justify-center bg-gray-950 text-white">
              <AccentureLoader />
            </div>
          )}

          <div className={`relative mx-auto ${pageReady ? 'shadow-2xl bg-white text-gray-900 min-h-full sm:min-h-[800px] w-max' : 'opacity-0 pointer-events-none w-max'}`}>
            <Document
              file={typeof url === 'string' && url.startsWith('http') ? { url } : url}
              onLoadSuccess={onDocumentLoadSuccess}
              loading={<></>}
              error={<div className="flex items-center justify-center h-full text-red-400">Failed to load PDF. Cross-Origin (CORS) might be blocking the request.</div>}
            >
              <Page 
                pageNumber={pageNumber} 
                scale={scale} 
                className="relative"
                renderTextLayer={true}
                renderAnnotationLayer={false}
                onRenderSuccess={onPageRenderSuccess}
                loading={<></>}
              >
                {renderHighlights()}
              </Page>
            </Document>
          </div>
        </div>

      </div>
    </div>
  );
}
