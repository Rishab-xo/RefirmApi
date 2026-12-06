'use client';

import { Braces } from 'lucide-react';
import { useId } from 'react';
import { Button } from '@/components/ui/Button';
import { Dialog, DialogBody, DialogCard, DialogFooter, DialogHeader } from '@/components/ui/Dialog';
import { LEGAL_SMART_VARIABLES, type SmartVariableSpec } from '../extensions/SmartVariableNode';

interface SmartVariablePickerDialogProps {
  open: boolean;
  values?: Record<string, string>;
  onClose: () => void;
  onSelect: (variable: SmartVariableSpec) => void;
}

/**
 * Compact picker for inserting inline dynamic matter fields (`{{Client Name}}`, etc.).
 */
export function SmartVariablePickerDialog({
  open,
  values,
  onClose,
  onSelect,
}: SmartVariablePickerDialogProps) {
  const titleId = useId();

  return (
    <Dialog
      open={open}
      onClose={onClose}
      labelledBy={titleId}
      className="app-dialog !w-[min(460px,calc(100vw-32px))]"
    >
      <DialogCard className="flex max-h-[90dvh] flex-col overflow-hidden">
        <DialogHeader
          title={
            <span className="flex items-center gap-2">
              <Braces size={17} className="text-[#963417]" aria-hidden="true" />
              <span>Insert Smart Variable</span>
            </span>
          }
          titleId={titleId}
          onClose={onClose}
        />

        <DialogBody className="flex flex-1 flex-col gap-2 overflow-y-auto">
          <p className="text-xs text-[#3A3A3A]/75">
            Smart variables automatically resolve when matching matter particulars are filled.
          </p>
          <div className="flex flex-col gap-1.5">
            {LEGAL_SMART_VARIABLES.map((item) => {
              const resolved = values?.[item.variableKey]?.trim();
              return (
                <button
                  key={item.variableKey}
                  type="button"
                  onClick={() => onSelect(item)}
                  className="flex items-center justify-between gap-3 rounded-xl border border-[#E7E7E4] bg-white px-3.5 py-2.5 text-left transition-colors hover:border-[#963417]/35 hover:bg-[#FAF6F2]"
                >
                  <div>
                    <p className="text-xs font-semibold text-[#111110]">{item.label}</p>
                    <p className="text-[11px] text-[#3A3A3A]/60">
                      {resolved ? `Current: ${resolved}` : `Token: {{${item.label}}}`}
                    </p>
                  </div>
                  <span className="rounded-md bg-[#FFF5EF] px-2 py-0.5 font-mono text-[11px] text-[#963417]">
                    {`{{${item.variableKey}}}`}
                  </span>
                </button>
              );
            })}
          </div>
        </DialogBody>

        <DialogFooter>
          <Button variant="secondary" size="sm" onClick={onClose}>
            Cancel
          </Button>
        </DialogFooter>
      </DialogCard>
    </Dialog>
  );
}
