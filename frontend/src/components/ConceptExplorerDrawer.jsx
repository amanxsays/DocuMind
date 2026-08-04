import React, { useState, useEffect } from 'react';
import { authenticatedFetch } from '../services/chat/authenticatedFetch';

export default function ConceptExplorerDrawer({ isOpen, onClose, conceptId, sessionId }) {
  const [loading, setLoading] = useState(true);
  const [data, setData] = useState(null);
  const [showAllSnippets, setShowAllSnippets] = useState(false);

  useEffect(() => {
    if (!isOpen || !conceptId || !sessionId) return;

    setLoading(true);
    setData(null);
    setShowAllSnippets(false);

    // Deterministic Knowledge Index — zero LLM, instant
    authenticatedFetch(`/api/knowledge/${sessionId}/concept?name=${encodeURIComponent(conceptId)}`)
      .then(res => res.ok ? res.json() : null)
      .then(json => {
        setData(json);
        setLoading(false);
      })
      .catch(() => setLoading(false));
  }, [isOpen, conceptId, sessionId]);

  if (!isOpen) return null;

  const importancePct = data ? Math.round((data.importance || 0) * 100) : 0;
  const representativeSnippet = data?.snippets?.find(s => s.isRepresentative);
  const otherSnippets = data?.snippets?.filter(s => !s.isRepresentative) ?? [];
  const visibleOtherSnippets = showAllSnippets ? otherSnippets : otherSnippets.slice(0, 2);

  return (
    <div className={`fixed inset-y-0 right-0 w-full md:w-[460px] bg-[var(--color-bg-base)] border-l border-[var(--color-border)] shadow-2xl z-50 transform transition-transform duration-300 ease-in-out ${isOpen ? 'translate-x-0' : 'translate-x-full'} flex flex-col`}>

      {/* Header */}
      <div className="flex-none p-5 border-b border-[var(--color-border)] flex items-start justify-between gap-3">
        <div className="min-w-0">
          <h2 className="text-lg font-bold text-primary truncate">{data?.displayName || conceptId}</h2>
          {data && (
            <div className="flex items-center gap-2 mt-1">
              <span className="text-[11px] px-2 py-0.5 rounded-full bg-[var(--color-bg-surface)] border border-[var(--color-border)] text-secondary font-medium">
                {data.type || 'UNKNOWN'}
              </span>
              {data.aliases?.length > 0 && (
                <span className="text-[11px] text-tertiary">
                  Also: <span className="text-secondary font-medium">{data.aliases.map(a => a.alias).join(', ')}</span>
                </span>
              )}
            </div>
          )}
        </div>
        <button
          onClick={onClose}
          className="flex-none p-1.5 rounded-full hover:bg-[var(--color-bg-surface-hover)] text-secondary transition-colors"
        >
          <svg className="w-5 h-5" fill="none" viewBox="0 0 24 24" stroke="currentColor">
            <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2" d="M6 18L18 6M6 6l12 12" />
          </svg>
        </button>
      </div>

      <div className="flex-1 overflow-y-auto p-5 space-y-5">
        {loading ? (
          <div className="flex flex-col items-center justify-center p-12 gap-3">
            <div className="animate-spin w-6 h-6 border-2 border-purple-500 border-t-transparent rounded-full" />
            <p className="text-sm text-secondary">Loading from Knowledge Index...</p>
          </div>
        ) : !data ? (
          <div className="text-center p-8">
            <p className="text-sm text-secondary">This concept hasn't been indexed yet.</p>
            <p className="text-xs text-tertiary mt-1">Try ingesting a document that contains "{conceptId}".</p>
          </div>
        ) : (
          <>
            {/* Stats bar */}
            <section className="flex items-center gap-4 p-3 rounded-xl bg-[var(--color-bg-surface)] border border-[var(--color-border)]">
              <div className="text-center">
                <p className="text-lg font-bold text-primary">{data.mentionCount}</p>
                <p className="text-[10px] text-tertiary">Mentions</p>
              </div>
              <div className="w-px h-8 bg-[var(--color-border)]" />
              <div className="text-center">
                <p className="text-lg font-bold text-primary">{data.documentCount}</p>
                <p className="text-[10px] text-tertiary">Documents</p>
              </div>
              <div className="w-px h-8 bg-[var(--color-border)]" />
              <div className="text-center">
                <p className="text-lg font-bold text-primary">{data.pages?.length ?? 0}</p>
                <p className="text-[10px] text-tertiary">Pages</p>
              </div>
              {importancePct > 0 && (
                <>
                  <div className="w-px h-8 bg-[var(--color-border)]" />
                  <div className="flex-1">
                    <div className="flex justify-between mb-1">
                      <span className="text-[10px] text-tertiary">Importance</span>
                      <span className="text-[10px] text-secondary font-medium">{importancePct}%</span>
                    </div>
                    <div className="h-1.5 bg-[var(--color-border)] rounded-full overflow-hidden">
                      <div
                        className="h-full bg-purple-500 rounded-full transition-all duration-500"
                        style={{ width: `${importancePct}%` }}
                      />
                    </div>
                  </div>
                </>
              )}
            </section>

            {/* Source documents */}
            {data.documents?.length > 0 && (
              <section>
                <div className="flex items-center gap-2 mb-2">
                  <span className="text-base">📚</span>
                  <h3 className="text-sm font-semibold text-primary">Appears in</h3>
                </div>
                <div className="space-y-1">
                  {data.documents.map((doc, i) => (
                    <div key={i} className="flex items-center gap-2 text-sm text-secondary">
                      <svg className="w-3.5 h-3.5 text-purple-500 shrink-0" fill="none" viewBox="0 0 24 24" stroke="currentColor">
                        <path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2" d="M9 12h6m-6 4h6m2 5H7a2 2 0 01-2-2V5a2 2 0 012-2h5.586a1 1 0 01.707.293l5.414 5.414a1 1 0 01.293.707V19a2 2 0 01-2 2z" />
                      </svg>
                      <span className="truncate">{doc}</span>
                    </div>
                  ))}
                </div>
              </section>
            )}

            {/* Pages */}
            {data.pages?.length > 0 && (
              <section>
                <div className="flex items-center gap-2 mb-2">
                  <span className="text-base">📄</span>
                  <h3 className="text-sm font-semibold text-primary">Appears on</h3>
                </div>
                <div className="flex flex-wrap gap-1.5">
                  {data.pages.map((p, i) => (
                    <span key={i} className="px-2 py-0.5 rounded-md bg-[var(--color-bg-surface)] border border-[var(--color-border)] text-xs text-secondary font-medium">
                      Page {p}
                    </span>
                  ))}
                </div>
              </section>
            )}

            {/* Representative mention */}
            {representativeSnippet && (
              <section>
                <div className="flex items-center gap-2 mb-2">
                  <span className="text-base">✦</span>
                  <h3 className="text-sm font-semibold text-primary">Representative Mention</h3>
                </div>
                <div className="bg-purple-500/5 border border-purple-500/20 rounded-xl p-3">
                  <p className="text-sm text-primary italic leading-relaxed">&ldquo;{representativeSnippet.text}&rdquo;</p>
                  {representativeSnippet.page && (
                    <p className="text-[11px] text-tertiary mt-2">Page {representativeSnippet.page}</p>
                  )}
                </div>
              </section>
            )}

            {/* Other mentions */}
            {otherSnippets.length > 0 && (
              <section>
                <div className="flex items-center justify-between mb-2">
                  <div className="flex items-center gap-2">
                    <span className="text-base">📍</span>
                    <h3 className="text-sm font-semibold text-primary">Other Mentions</h3>
                  </div>
                  {otherSnippets.length > 2 && (
                    <button
                      onClick={() => setShowAllSnippets(v => !v)}
                      className="text-[11px] text-purple-500 hover:text-purple-600 font-medium"
                    >
                      {showAllSnippets ? 'Show less' : `Show all ${otherSnippets.length}`}
                    </button>
                  )}
                </div>
                <div className="space-y-2">
                  {visibleOtherSnippets.map((s, i) => (
                    <div key={i} className="bg-[var(--color-bg-surface)] border border-[var(--color-border)] rounded-xl p-3">
                      <p className="text-sm text-primary italic leading-relaxed">&ldquo;{s.text}&rdquo;</p>
                      {s.page && <p className="text-[11px] text-tertiary mt-1">Page {s.page}</p>}
                    </div>
                  ))}
                </div>
              </section>
            )}

            {/* Media */}
            {data.media?.length > 0 && (
              <section>
                <div className="flex items-center gap-2 mb-2">
                  <span className="text-base">🖼</span>
                  <h3 className="text-sm font-semibold text-primary">Media ({data.media.length})</h3>
                </div>
                <div className="grid grid-cols-2 gap-2">
                  {data.media.map((m, i) => (
                    <div key={i} className="relative aspect-video rounded-lg overflow-hidden bg-black/10 border border-[var(--color-border)] group">
                      {m.mediaType === 'VIDEO' ? (
                        <div className="w-full h-full flex items-center justify-center bg-black/20">
                          <svg className="w-8 h-8 text-white/70" fill="currentColor" viewBox="0 0 24 24">
                            <path d="M8 5v14l11-7z" />
                          </svg>
                        </div>
                      ) : (
                        <img src={m.thumbnailUrl || m.mediaUrl} alt={m.caption} className="w-full h-full object-cover" />
                      )}
                      {m.caption && (
                        <div className="absolute inset-x-0 bottom-0 p-1.5 bg-gradient-to-t from-black/60 to-transparent text-[10px] text-white font-medium truncate opacity-0 group-hover:opacity-100 transition-opacity">
                          {m.caption}
                        </div>
                      )}
                    </div>
                  ))}
                </div>
              </section>
            )}

            {/* Related Concepts */}
            {data.related?.length > 0 && (
              <section>
                <div className="flex items-center gap-2 mb-2">
                  <span className="text-base">🔗</span>
                  <h3 className="text-sm font-semibold text-primary">Related Concepts</h3>
                </div>
                <div className="flex flex-wrap gap-1.5">
                  {data.related.map((c, i) => (
                    <button
                      key={i}
                      onClick={() => {
                        /* future: navigate to related concept */
                      }}
                      className="flex items-center gap-1.5 px-2.5 py-1 rounded-lg bg-purple-500/10 border border-purple-500/20 text-xs font-medium text-purple-600 dark:text-purple-400 hover:bg-purple-500/20 transition-colors"
                    >
                      {c.name}
                      <span className="text-[10px] opacity-60">×{Math.round(c.weight)}</span>
                    </button>
                  ))}
                </div>
              </section>
            )}
          </>
        )}
      </div>
    </div>
  );
}
