'use client';

import { FileText } from 'lucide-react';
import { useId } from 'react';
import { Button } from '@/components/ui/Button';
import { Dialog, DialogBody, DialogCard, DialogFooter, DialogHeader } from '@/components/ui/Dialog';
import { Input, Select } from '@/components/ui/Field';
import { cn } from '@/lib/cn';
import {
  LEGAL_PAGE_SIZE_OPTIONS,
  type LegalPageConfig,
  type LegalPageSizeKey,
} from '../extensions';

interface PageSetupDialogProps {
  open: boolean;
  config: LegalPageConfig;
  onChange: (patch: Partial<LegalPageConfig>) => void;
  onClose: () => void;
}

/**
 * Dialog for choosing paper size (A4 / Legal / Letter), toggling Paginated Sheet vs.
 * Continuous Web View, and editing live document headers/footers with `{page}` tokens.
 */
export function PageSetupDialog({ open, config, onChange, onClose }: PageSetupDialogProps) {
  const titleId = useId();

  return (
    <Dialog
      open={open}
      onClose={onClose}
      labelledBy={titleId}
      className="app-dialog !w-[min(520px,calc(100vw-32px))]"
    >
      <DialogCard className="flex max-h-[90dvh] flex-col overflow-hidden">
        <DialogHeader
          title={
            <span className="flex items-center gap-2">
              <FileText size={18} className="text-[#963417]" aria-hidden="true" />
              <span>Page Setup &amp; Headers</span>
            </span>
          }
          titleId={titleId}
          onClose={onClose}
        />

        <DialogBody className="flex flex-1 flex-col gap-4 overflow-y-auto">
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div>
              <label
                htmlFor="page-size-select"
                className="mb-1.5 block text-xs font-semibold text-[#111110]"
              >
                Paper Size
              </label>
              <Select
                id="page-size-select"
                value={config.pageSize}
                onChange={(event) => onChange({ pageSize: event.target.value as LegalPageSizeKey })}
              >
                {(Object.keys(LEGAL_PAGE_SIZE_OPTIONS) as LegalPageSizeKey[]).map((key) => (
                  <option key={key} value={key}>
                    {LEGAL_PAGE_SIZE_OPTIONS[key].label}
                  </option>
                ))}
              </Select>
            </div>

            <div>
              <span className="mb-1.5 block text-xs font-semibold text-[#111110]">View Mode</span>
              <div className="grid grid-cols-2 gap-1.5 rounded-lg border border-[#E7E7E4] bg-[#FAF9F6] p-1">
                <button
                  type="button"
                  onClick={() => onChange({ paginated: true })}
                  className={cn(
                    'rounded-md px-2.5 py-1.5 text-xs font-medium transition-colors',
                    config.paginated
                      ? 'bg-[#111110] text-white'
                      : 'text-[#3A3A3A] hover:text-[#111110]',
                  )}
                >
                  Paginated
                </button>
                <button
                  type="button"
                  onClick={() => onChange({ paginated: false })}
                  className={cn(
                    'rounded-md px-2.5 py-1.5 text-xs font-medium transition-colors',
                    !config.paginated
                      ? 'bg-[#111110] text-white'
                      : 'text-[#3A3A3A] hover:text-[#111110]',
                  )}
                >
                  Continuous
                </button>
              </div>
            </div>
          </div>

          <div className="rounded-xl border border-[#E7E7E4] bg-[#FAF9F6] p-3.5">
            <p className="mb-2.5 text-xs font-semibold text-[#111110]">Running Header</p>
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div>
                <label
                  htmlFor="header-left-input"
                  className="mb-1 block text-[11px] font-medium text-[#3A3A3A]/75"
                >
                  Header Left
                </label>
                <Input
                  id="header-left-input"
                  type="text"
                  maxLength={120}
                  placeholder="e.g. Writ Petition No. ___"
                  value={config.headerLeft}
                  onChange={(event) => onChange({ headerLeft: event.target.value })}
                />
              </div>
              <div>
                <label
                  htmlFor="header-right-input"
                  className="mb-1 block text-[11px] font-medium text-[#3A3A3A]/75"
                >
                  Header Right
                </label>
                <Input
                  id="header-right-input"
                  type="text"
                  maxLength={120}
                  placeholder="e.g. Confidential"
                  value={config.headerRight}
                  onChange={(event) => onChange({ headerRight: event.target.value })}
                />
              </div>
            </div>
          </div>

          <div className="rounded-xl border border-[#E7E7E4] bg-[#FAF9F6] p-3.5">
            <div className="mb-2.5 flex items-center justify-between gap-2">
              <p className="text-xs font-semibold text-[#111110]">Running Footer</p>
              <span className="text-[11px] text-[#3A3A3A]/65">
                Use <code className="rounded bg-white px-1 py-0.5 text-[#963417]">{'{page}'}</code>{' '}
                for page number
              </span>
            </div>
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div>
                <label
                  htmlFor="footer-left-input"
                  className="mb-1 block text-[11px] font-medium text-[#3A3A3A]/75"
                >
                  Footer Left
                </label>
                <Input
                  id="footer-left-input"
                  type="text"
                  maxLength={120}
                  placeholder="e.g. Draft"
                  value={config.footerLeft}
                  onChange={(event) => onChange({ footerLeft: event.target.value })}
                />
              </div>
              <div>
                <label
                  htmlFor="footer-right-input"
                  className="mb-1 block text-[11px] font-medium text-[#3A3A3A]/75"
                >
                  Footer Right
                </label>
                <Input
                  id="footer-right-input"
                  type="text"
                  maxLength={120}
                  placeholder="e.g. Page {page}"
                  value={config.footerRight}
                  onChange={(event) => onChange({ footerRight: event.target.value })}
                />
              </div>
            </div>
          </div>
        </DialogBody>

        <DialogFooter>
          <Button variant="primary" size="sm" onClick={onClose}>
            Done
          </Button>
        </DialogFooter>
      </DialogCard>
    </Dialog>
  );
}
