import React from "react";
import { X } from "lucide-react";
import { ShareLinkCard, type ShareLinkCardProps } from "./ShareLinkCard";

interface ShareModalProps extends ShareLinkCardProps {
  onClose: () => void;
}

/** Share dialog for the file manager and the Windows Explorer right-click menu. */
export const ShareModal: React.FC<ShareModalProps> = ({ onClose, ...card }) => (
  <div className="fixed inset-0 z-50 bg-black/65 backdrop-blur-[2px] flex items-center justify-center p-4">
    <div
      role="dialog"
      aria-modal="true"
      aria-label="Share via Link"
      className="w-full max-w-2xl max-h-[90vh] flex flex-col gap-2"
    >
      <button
        type="button"
        onClick={onClose}
        className="self-end px-3 py-1.5 rounded-lg bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#E5E7EB] flex items-center gap-1.5 cursor-pointer"
      >
        <X className="w-3.5 h-3.5" />
        Close
      </button>
      <div className="overflow-y-auto">
        <ShareLinkCard {...card} />
      </div>
    </div>
  </div>
);
