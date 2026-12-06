'use client';

import type { Editor } from '@tiptap/core';
import { FilePlus2, FileText, Loader2, Plus, Trash2, Upload, X } from 'lucide-react';
import { useId, useRef, useState, type ChangeEvent, type FormEvent } from 'react';
import { Button } from '@/components/ui/Button';
import { Input } from '@/components/ui/Field';
import { MatterDossierIcon, StatutePillarIcon } from '@/components/ui/RefirmIcons';
import { useToast } from '@/components/ui/Toast';
import { LEGAL_SMART_VARIABLES, type SmartVariableSpec } from '../../extensions/SmartVariableNode';
import { importDocxFile } from '../../lib/docxImport';
import type { CaseBundleItem } from '../../types/persistence';

interface CaseBundlePanelProps {
  open: boolean;
  onClose: () => void;
  matterTitle?: string | null;
  editor: Editor | null;
  variableValues: Record<string, string>;
  onVariableChange: (key: string, value: string) => void;
  onSyncToCauseTitle: () => void;
  bundleItems: CaseBundleItem[];
  onToggleBundleItem: (id: string) => void;
  onAddBundleItem: (item: Omit<CaseBundleItem, 'id' | 'charCount'>) => void;
  onDeleteBundleItem: (id: string) => void;
}

function htmlToPlainText(html: string): string {
  return html
    .replace(/<\/(p|div|li|h[1-6]|tr)>/gi, '\n')
    .replace(/<br\s*\/?>/gi, '\n')
    .replace(/<[^>]+>/g, ' ')
    .replace(/&nbsp;/gi, ' ')
    .replace(/&amp;/gi, '&')
    .replace(/&lt;/gi, '<')
    .replace(/&gt;/gi, '>')
    .replace(/[ \t]+\n/g, '\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim();
}

/**
 * Right-side Matter Context & Case Bundle panel:
 * live Smart Variable fields + Sync to Cause Title + AI Grounding files/notes.
 */
export function CaseBundlePanel({
  open,
  onClose,
  matterTitle,
  editor,
  variableValues,
  onVariableChange,
  onSyncToCauseTitle,
  bundleItems,
  onToggleBundleItem,
  onAddBundleItem,
  onDeleteBundleItem,
}: CaseBundlePanelProps) {
  const showToast = useToast();
  const fileInputRef = useRef<HTMLInputElement>(null);
  const noteTitleId = useId();
  const noteBodyId = useId();

  const [addingNote, setAddingNote] = useState(false);
  const [noteTitle, setNoteTitle] = useState('');
  const [noteBody, setNoteBody] = useState('');
  const [uploading, setUploading] = useState(false);

  if (!open) return null;

  const activeBundleCount = bundleItems.filter((item) => item.includedInAi).length;

  const handleInsertVariable = (spec: SmartVariableSpec) => {
    if (!editor) return;
    editor.commands.insertSmartVariable({
      variableKey: spec.variableKey,
      label: spec.label,
      fallback: spec.fallback,
    });
    showToast(`Inserted {{${spec.label}}}`);
  };

  const handleCreateNote = (event: FormEvent) => {
    event.preventDefault();
    const cleanBody = noteBody.trim();
    if (!cleanBody) return;
    const cleanTitle = noteTitle.trim() || 'Counsel Context Note';
    onAddBundleItem({
      title: cleanTitle,
      source: 'note',
      excerpt: cleanBody,
      includedInAi: true,
    });
    setNoteTitle('');
    setNoteBody('');
    setAddingNote(false);
    showToast(`Added "${cleanTitle}" to Case Bundle`);
  };

  const handleFileUpload = async (event: ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file) return;

    const lower = file.name.toLowerCase();
    if (!lower.endsWith('.docx') && !lower.endsWith('.txt')) {
      showToast('Please select a .docx or .txt file for Case Bundle grounding.');
      return;
    }

    setUploading(true);
    try {
      let extractedText = '';
      if (lower.endsWith('.txt')) {
        extractedText = (await file.text()).trim();
      } else {
        const res = await importDocxFile(file);
        extractedText = htmlToPlainText(res.html);
      }

      if (!extractedText) {
        showToast('No readable text found in that file.');
        return;
      }

      onAddBundleItem({
        title: file.name.replace(/\.(docx|txt)$/i, ''),
        source: 'upload',
        fileName: file.name,
        excerpt: extractedText.slice(0, 8000),
        includedInAi: true,
      });
      showToast(`Attached "${file.name}" for AI grounding`);
    } catch (err) {
      showToast(err instanceof Error ? err.message : 'Unable to read context file.');
    } finally {
      setUploading(false);
    }
  };

  return (
    <aside
      aria-label="Matter Context and Case Bundle"
      className="fixed inset-y-0 right-0 z-30 flex h-full w-full min-w-0 flex-col border-l border-[#E7E7E4] bg-white shadow-xl sm:static sm:z-auto sm:w-[350px] sm:shrink-0 sm:shadow-none"
    >
      <input
        ref={fileInputRef}
        type="file"
        accept=".docx,.txt,text/plain,application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        aria-label="Upload case context document"
        className="hidden"
        onChange={handleFileUpload}
      />

      <div className="flex items-center justify-between border-b border-[#E7E7E4]/85 px-4 py-3">
        <div className="flex items-center gap-2 min-w-0">
          <span className="inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-md bg-[#FFF5EF] text-[#963417]">
            <MatterDossierIcon size={14} aria-hidden="true" />
          </span>
          <div className="min-w-0">
            <h3 className="truncate text-[13px] font-semibold text-[#111110]">Case Bundle</h3>
            <p className="truncate text-[11px] text-[#3A3A3A]/65">
              {matterTitle ? matterTitle : `${activeBundleCount} grounded file(s)`}
            </p>
          </div>
        </div>
        <Button variant="ghost" size="sm" iconOnly aria-label="Close case bundle" onClick={onClose}>
          <X size={15} aria-hidden="true" />
        </Button>
      </div>

      <div className="flex-1 space-y-5 overflow-y-auto px-4 py-3.5">
        {/* 1. Smart Variables Section */}
        <section aria-label="Smart variables">
          <div className="mb-2.5 flex items-center justify-between gap-2">
            <div>
              <h4 className="text-xs font-semibold tracking-wide text-[#111110] uppercase">
                Matter Fields
              </h4>
              <p className="text-[11px] text-[#3A3A3A]/60">Live-bound to inline Smart Variables</p>
            </div>
            <Button
              variant="secondary"
              size="sm"
              onClick={onSyncToCauseTitle}
              title="Sync court, case number, and party names into Cause Title"
            >
              <StatutePillarIcon size={12} aria-hidden="true" />
              <span>Sync Cause Title</span>
            </Button>
          </div>

          <div className="space-y-2.5">
            {LEGAL_SMART_VARIABLES.map((spec) => {
              const value = variableValues[spec.variableKey] ?? '';
              return (
                <div key={spec.variableKey} className="flex flex-col gap-1">
                  <div className="flex items-center justify-between">
                    <label
                      htmlFor={`sv-${spec.variableKey}`}
                      className="text-[11.5px] font-medium text-[#232323]"
                    >
                      {spec.label}
                    </label>
                    <button
                      type="button"
                      onClick={() => handleInsertVariable(spec)}
                      className="inline-flex items-center gap-0.5 rounded px-1.5 py-0.5 text-[10.5px] font-medium text-[#963417] hover:bg-[#FFF5EF]"
                      title={`Insert {{${spec.label}}} at cursor`}
                    >
                      <Plus size={10} aria-hidden="true" />
                      <span>Insert</span>
                    </button>
                  </div>
                  <Input
                    id={`sv-${spec.variableKey}`}
                    value={value}
                    placeholder={spec.fallback}
                    onChange={(e) => onVariableChange(spec.variableKey, e.target.value)}
                    className="h-8 text-xs"
                  />
                </div>
              );
            })}
          </div>
        </section>

        {/* 2. Case Bundle (AI Grounding) Section */}
        <section aria-label="Case bundle context" className="border-t border-[#E7E7E4] pt-4">
          <div className="mb-2.5 flex items-center justify-between gap-2">
            <div>
              <h4 className="text-xs font-semibold tracking-wide text-[#111110] uppercase">
                AI Grounding Context
              </h4>
              <p className="text-[11px] text-[#3A3A3A]/60">
                {activeBundleCount} of {bundleItems.length} item(s) active for AI
              </p>
            </div>
            <div className="flex items-center gap-1">
              <Button
                variant="ghost"
                size="sm"
                onClick={() => setAddingNote((v) => !v)}
                title="Add text context note"
              >
                <FilePlus2 size={13} aria-hidden="true" />
                <span>Note</span>
              </Button>
              <Button
                variant="secondary"
                size="sm"
                disabled={uploading}
                onClick={() => fileInputRef.current?.click()}
                title="Upload .docx or .txt file"
              >
                {uploading ? (
                  <Loader2 size={12} className="animate-spin" aria-hidden="true" />
                ) : (
                  <Upload size={12} aria-hidden="true" />
                )}
                <span>Upload</span>
              </Button>
            </div>
          </div>

          {addingNote && (
            <form
              onSubmit={handleCreateNote}
              className="mb-3 space-y-2 rounded-xl border border-[#E7E7E4] bg-[#FAF9F6] p-2.5"
            >
              <div>
                <label htmlFor={noteTitleId} className="sr-only">
                  Context note title
                </label>
                <Input
                  id={noteTitleId}
                  value={noteTitle}
                  onChange={(e) => setNoteTitle(e.target.value)}
                  placeholder="Title (e.g. FIR Summary / Client Chronology)"
                  className="h-8 bg-white text-xs"
                />
              </div>
              <div>
                <label htmlFor={noteBodyId} className="sr-only">
                  Context note excerpt
                </label>
                <textarea
                  id={noteBodyId}
                  rows={3}
                  value={noteBody}
                  onChange={(e) => setNoteBody(e.target.value)}
                  placeholder="Paste key facts, dates, FIR extract, or notice particulars..."
                  className="w-full resize-none rounded-lg border border-[#D4D3CE] bg-white px-2.5 py-1.5 text-xs text-[#111110] outline-none focus:border-[#963417]"
                />
              </div>
              <div className="flex justify-end gap-1.5">
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  onClick={() => setAddingNote(false)}
                >
                  Cancel
                </Button>
                <Button type="submit" variant="primary" size="sm" disabled={!noteBody.trim()}>
                  Add to Bundle
                </Button>
              </div>
            </form>
          )}

          {bundleItems.length === 0 ? (
            <div className="rounded-xl border border-dashed border-[#E7E7E4] bg-[#FAF9F6] p-3.5 text-xs text-[#3A3A3A]/70">
              No case files or notes attached yet. Add a note or upload a `.docx`/`.txt` brief so AI
              drafting stays strictly grounded in your matter facts.
            </div>
          ) : (
            <ul className="space-y-2">
              {bundleItems.map((item) => {
                const tokenEst = Math.max(1, Math.round(item.charCount / 4));
                return (
                  <li
                    key={item.id}
                    className="rounded-xl border border-[#E7E7E4] bg-[#FAF9F6] p-2.5 text-xs"
                  >
                    <div className="flex items-start gap-2">
                      <input
                        type="checkbox"
                        aria-label={`Include ${item.title} in AI context`}
                        checked={item.includedInAi}
                        onChange={() => onToggleBundleItem(item.id)}
                        className="mt-0.5 h-3.5 w-3.5 shrink-0 accent-[#963417]"
                      />
                      <div className="min-w-0 flex-1">
                        <div className="flex items-center justify-between gap-1.5">
                          <span className="inline-flex items-center gap-1 truncate font-semibold text-[#111110]">
                            <FileText
                              size={12}
                              className="shrink-0 text-[#963417]"
                              aria-hidden="true"
                            />
                            <span className="truncate">{item.title}</span>
                          </span>
                          <span className="shrink-0 text-[10px] text-[#3A3A3A]/55 tabular-nums">
                            ~{tokenEst} tok
                          </span>
                        </div>
                        <p className="mt-1 line-clamp-2 text-[11px] leading-snug text-[#3A3A3A]/75">
                          {item.excerpt}
                        </p>
                      </div>
                      {item.source !== 'matter' && (
                        <button
                          type="button"
                          onClick={() => onDeleteBundleItem(item.id)}
                          aria-label={`Remove ${item.title}`}
                          className="inline-flex h-6 w-6 shrink-0 items-center justify-center rounded text-[#3A3A3A]/50 hover:bg-rose-50 hover:text-rose-700"
                        >
                          <Trash2 size={12} aria-hidden="true" />
                        </button>
                      )}
                    </div>
                  </li>
                );
              })}
            </ul>
          )}
        </section>
      </div>
    </aside>
  );
}
