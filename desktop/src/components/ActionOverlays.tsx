import React, { useEffect, useLayoutEffect, useRef, useState } from "react";
import { AlertTriangle, Edit3, X } from "lucide-react";

export interface ContextMenuItem {
  id: string;
  label: string;
  icon?: React.ComponentType<{ className?: string }>;
  shortcut?: string;
  danger?: boolean;
  disabled?: boolean;
  dividerBefore?: boolean;
  onClick: () => void;
}

interface ContextMenuProps {
  x: number;
  y: number;
  items: ContextMenuItem[];
  onClose: () => void;
}

export const ContextMenu: React.FC<ContextMenuProps> = ({ x, y, items, onClose }) => {
  const menuRef = useRef<HTMLDivElement | null>(null);
  const [pos, setPos] = useState({ left: x, top: y });

  useLayoutEffect(() => {
    const el = menuRef.current;
    if (!el) return;
    const rect = el.getBoundingClientRect();
    const maxLeft = Math.max(8, window.innerWidth - rect.width - 8);
    const maxTop = Math.max(8, window.innerHeight - rect.height - 8);
    setPos({
      left: Math.min(Math.max(8, x), maxLeft),
      top: Math.min(Math.max(8, y), maxTop),
    });
  }, [x, y, items.length]);

  useEffect(() => {
    const onPointerDown = (e: MouseEvent) => {
      if (menuRef.current && !menuRef.current.contains(e.target as Node)) {
        onClose();
      }
    };
    const onWindowBlur = () => onClose();
    window.addEventListener("mousedown", onPointerDown, true);
    window.addEventListener("blur", onWindowBlur);
    return () => {
      window.removeEventListener("mousedown", onPointerDown, true);
      window.removeEventListener("blur", onWindowBlur);
    };
  }, [onClose]);

  return (
    <div
      ref={menuRef}
      style={{ left: pos.left, top: pos.top }}
      onContextMenu={(e) => e.preventDefault()}
      className="fixed z-50 min-w-[208px] py-1.5 rounded-xl bg-[#1B1D22] border border-[#2F3440] shadow-2xl select-none"
    >
      {items.map((item) => {
        const Icon = item.icon;
        return (
          <React.Fragment key={item.id}>
            {item.dividerBefore && <div className="my-1 border-t border-[#2A2D36]" />}
            <button
              type="button"
              disabled={item.disabled}
              onClick={() => {
                if (item.disabled) return;
                onClose();
                item.onClick();
              }}
              className={`w-full px-3 py-1.5 flex items-center justify-between gap-4 text-left text-[12px] transition-colors ${
                item.disabled
                  ? "opacity-40 cursor-not-allowed text-[#7C8494]"
                  : item.danger
                  ? "text-red-400 hover:bg-red-500/12 cursor-pointer"
                  : "text-[#E5E7EB] hover:bg-white/[0.06] cursor-pointer"
              }`}
            >
              <span className="flex items-center gap-2 min-w-0">
                {Icon && <Icon className="w-3.5 h-3.5 shrink-0" />}
                <span className="truncate">{item.label}</span>
              </span>
              {item.shortcut && (
                <span className="text-[10px] text-[#7C8494] font-mono shrink-0">
                  {item.shortcut}
                </span>
              )}
            </button>
          </React.Fragment>
        );
      })}
    </div>
  );
};

interface ConfirmDeleteModalProps {
  title: string;
  message: string;
  items: string[];
  confirmLabel?: string;
  busy?: boolean;
  onCancel: () => void;
  onConfirm: () => void;
}

export const ConfirmDeleteModal: React.FC<ConfirmDeleteModalProps> = ({
  title,
  message,
  items,
  confirmLabel = "Delete",
  busy = false,
  onCancel,
  onConfirm,
}) => {
  const previewItems = items.slice(0, 6);
  const extraCount = Math.max(0, items.length - previewItems.length);

  return (
    <div
      className="fixed inset-0 z-50 bg-black/65 backdrop-blur-[2px] flex items-center justify-center p-4"
      onClick={() => !busy && onCancel()}
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className="w-full max-w-md bg-[#1B1D22] border border-[#2A2D36] rounded-2xl shadow-2xl overflow-hidden"
      >
        <div className="px-5 py-4 border-b border-[#2A2D36] flex items-center justify-between">
          <div className="flex items-center gap-2.5">
            <div className="w-8 h-8 rounded-lg bg-red-500/15 border border-red-500/25 flex items-center justify-center">
              <AlertTriangle className="w-4 h-4 text-red-400" />
            </div>
            <h3 className="text-[15px] font-semibold text-[#F1F3F5]">{title}</h3>
          </div>
          <button
            type="button"
            disabled={busy}
            onClick={onCancel}
            className="p-1.5 rounded-lg text-[#8B93A4] hover:text-white hover:bg-white/5 cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <div className="p-5 space-y-3">
          <p className="text-[13px] text-[#D1D5DB] leading-relaxed">{message}</p>
          {previewItems.length > 0 && (
            <div className="rounded-xl bg-[#151619] border border-[#2A2D36] px-3 py-2 space-y-1 max-h-36 overflow-y-auto">
              {previewItems.map((it) => (
                <div key={it} className="text-[12px] text-[#E5E7EB] truncate font-mono">
                  {it}
                </div>
              ))}
              {extraCount > 0 && (
                <div className="text-[11px] text-[#7C8494]">
                  …and {extraCount} more item{extraCount > 1 ? "s" : ""}
                </div>
              )}
            </div>
          )}
        </div>

        <div className="px-5 py-3.5 bg-[#151619]/60 border-t border-[#2A2D36] flex items-center justify-end gap-2">
          <button
            type="button"
            disabled={busy}
            onClick={onCancel}
            className="px-4 py-2 rounded-xl text-[13px] font-medium text-[#9CA3AF] hover:text-white hover:bg-white/5 cursor-pointer"
          >
            Cancel
          </button>
          <button
            type="button"
            disabled={busy}
            onClick={onConfirm}
            className="px-4 py-2 rounded-xl text-[13px] font-semibold bg-red-500 hover:bg-red-600 text-white cursor-pointer disabled:opacity-50"
          >
            {busy ? "Deleting..." : confirmLabel}
          </button>
        </div>
      </div>
    </div>
  );
};

interface RenameModalProps {
  title: string;
  subtitle?: string;
  initialValue: string;
  selectStemOnly?: boolean;
  busy?: boolean;
  onCancel: () => void;
  onConfirm: (newName: string) => void;
}

export const RenameModal: React.FC<RenameModalProps> = ({
  title,
  subtitle,
  initialValue,
  selectStemOnly = true,
  busy = false,
  onCancel,
  onConfirm,
}) => {
  const [value, setValue] = useState(initialValue);
  const inputRef = useRef<HTMLInputElement | null>(null);

  useEffect(() => {
    const el = inputRef.current;
    if (!el) return;
    el.focus();
    if (selectStemOnly) {
      const dotIdx = initialValue.lastIndexOf(".");
      if (dotIdx > 0) {
        el.setSelectionRange(0, dotIdx);
      } else {
        el.select();
      }
    } else {
      el.select();
    }
  }, [initialValue, selectStemOnly]);

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!value.trim() || busy) return;
    onConfirm(value.trim());
  };

  return (
    <div
      className="fixed inset-0 z-50 bg-black/65 backdrop-blur-[2px] flex items-center justify-center p-4"
      onClick={() => !busy && onCancel()}
    >
      <form
        onSubmit={handleSubmit}
        onClick={(e) => e.stopPropagation()}
        onKeyDown={(e) => {
          if (e.key === "Escape" && !busy) {
            e.stopPropagation();
            onCancel();
          }
        }}
        className="w-full max-w-sm bg-[#1B1D22] border border-[#2A2D36] rounded-2xl shadow-2xl overflow-hidden"
      >
        <div className="px-5 py-4 border-b border-[#2A2D36] flex items-center justify-between">
          <div className="flex items-center gap-2.5 min-w-0">
            <div className="w-8 h-8 rounded-lg bg-[var(--accent-soft)] flex items-center justify-center shrink-0">
              <Edit3 className="w-4 h-4 text-[var(--accent)]" />
            </div>
            <div className="min-w-0">
              <h3 className="text-[14px] font-semibold text-[#F1F3F5] truncate">{title}</h3>
              {subtitle && (
                <p className="text-[11px] text-[#8B93A4] truncate">{subtitle}</p>
              )}
            </div>
          </div>
          <button
            type="button"
            disabled={busy}
            onClick={onCancel}
            className="p-1.5 rounded-lg text-[#8B93A4] hover:text-white hover:bg-white/5 cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <div className="p-5">
          <input
            ref={inputRef}
            type="text"
            value={value}
            onChange={(e) => setValue(e.target.value)}
            className="w-full bg-[#151619] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl px-3 py-2 text-[13px] text-[#F1F3F5] outline-none"
          />
        </div>

        <div className="px-5 py-3.5 bg-[#151619]/60 border-t border-[#2A2D36] flex items-center justify-end gap-2">
          <button
            type="button"
            disabled={busy}
            onClick={onCancel}
            className="px-3.5 py-1.5 rounded-xl text-[12px] text-[#9CA3AF] hover:text-white hover:bg-white/5 cursor-pointer"
          >
            Cancel
          </button>
          <button
            type="submit"
            disabled={busy || !value.trim()}
            className="px-4 py-1.5 rounded-xl bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619] text-[12px] font-semibold cursor-pointer disabled:opacity-45"
          >
            {busy ? "Renaming..." : "Save Rename"}
          </button>
        </div>
      </form>
    </div>
  );
};
