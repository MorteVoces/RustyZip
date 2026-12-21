import React, { useEffect, useMemo, useRef, useState } from "react";
import {
  AlertCircle,
  Code2,
  ExternalLink,
  Eye,
  FileSpreadsheet,
  FileText,
  Loader2,
  Presentation,
  Search,
  X,
} from "lucide-react";
import {
  api,
  formatBytes,
  getBaseName,
  isPdfPath,
} from "../api/tauri";
import type {
  DocBlock,
  DocSheet,
  DocSlide,
  DocumentContent,
  DocumentViewerTarget,
} from "../types/rustyzip";

interface DocumentViewerModalProps {
  target: DocumentViewerTarget;
  onClose: () => void;
  onNotify: (msg: string, isError?: boolean) => void;
}

function getExtension(name: string): string {
  const clean = name.trim().toLowerCase();
  const dot = clean.lastIndexOf(".");
  return dot >= 0 ? clean.slice(dot + 1) : "";
}

function getFormatMeta(name: string): {
  badge: string;
  tone: string;
  Icon: React.ComponentType<{ className?: string }>;
} {
  const ext = getExtension(name);
  if (ext === "pdf") {
    return {
      badge: "PDF",
      tone: "bg-red-500/15 text-red-400 border-red-500/30",
      Icon: FileText,
    };
  }
  if (ext === "docx") {
    return {
      badge: "DOCX",
      tone: "bg-sky-500/15 text-sky-400 border-sky-500/30",
      Icon: FileText,
    };
  }
  if (["xlsx", "xls", "xlsm", "xlsb", "ods", "csv", "tsv"].includes(ext)) {
    return {
      badge: ext.toUpperCase(),
      tone: "bg-emerald-500/15 text-emerald-400 border-emerald-500/30",
      Icon: FileSpreadsheet,
    };
  }
  if (ext === "pptx") {
    return {
      badge: "PPTX",
      tone: "bg-amber-500/15 text-amber-400 border-amber-500/30",
      Icon: Presentation,
    };
  }
  if (ext === "md" || ext === "markdown") {
    return {
      badge: "MD",
      tone: "bg-[var(--accent-soft)] text-[var(--accent)] border-[var(--accent)]/30",
      Icon: Code2,
    };
  }
  return {
    badge: ext ? ext.toUpperCase() : "TEXT",
    tone: "bg-[#252831] text-[#D1D5DB] border-[#2A2D36]",
    Icon: FileText,
  };
}

function countOccurrences(haystack: string, needleLower: string): number {
  if (!needleLower || !haystack) return 0;
  const hayLower = haystack.toLowerCase();
  let count = 0;
  let pos = 0;
  while (pos <= hayLower.length - needleLower.length) {
    const idx = hayLower.indexOf(needleLower, pos);
    if (idx === -1) break;
    count += 1;
    pos = idx + needleLower.length;
  }
  return count;
}

function renderHighlighted(text: string, queryLower: string): React.ReactNode {
  if (!queryLower || !text) return text;
  const lower = text.toLowerCase();
  const firstIdx = lower.indexOf(queryLower);
  if (firstIdx === -1) return text;

  const nodes: React.ReactNode[] = [];
  let cursor = 0;
  let idx = firstIdx;
  let key = 0;
  while (idx !== -1) {
    if (idx > cursor) {
      nodes.push(text.slice(cursor, idx));
    }
    nodes.push(
      <mark
        key={key++}
        className="bg-[var(--accent)]/30 text-[#F1F3F5] rounded px-0.5 font-medium"
      >
        {text.slice(idx, idx + queryLower.length)}
      </mark>
    );
    cursor = idx + queryLower.length;
    idx = lower.indexOf(queryLower, cursor);
  }
  if (cursor < text.length) {
    nodes.push(text.slice(cursor));
  }
  return nodes;
}

// ---------------------------------------------------------------------------
// Safe pure-React Markdown Parser (zero dangerouslySetInnerHTML)
// ---------------------------------------------------------------------------

type MdNode =
  | { type: "heading"; level: number; text: string }
  | { type: "paragraph"; text: string }
  | { type: "code"; lang: string; code: string }
  | { type: "blockquote"; lines: string[] }
  | { type: "ul"; items: string[] }
  | { type: "ol"; items: string[] }
  | { type: "table"; headers: string[]; rows: string[][] }
  | { type: "hr" };

function splitTableLine(line: string): string[] {
  const trimmed = line.trim().replace(/^\|/, "").replace(/\|$/, "");
  return trimmed.split("|").map((cell) => cell.trim());
}

function isTableSeparatorLine(line: string): boolean {
  const trimmed = line.trim();
  if (!trimmed.includes("|") && !trimmed.includes("-")) return false;
  const cells = splitTableLine(trimmed);
  return (
    cells.length > 0 &&
    cells.every((c) => /^:?-{2,}:?$/.test(c.trim()))
  );
}

function parseMarkdown(source: string): MdNode[] {
  const lines = source.replace(/\r\n?/g, "\n").split("\n");
  const nodes: MdNode[] = [];
  let i = 0;

  while (i < lines.length) {
    const line = lines[i];
    const trimmed = line.trim();

    if (!trimmed) {
      i += 1;
      continue;
    }

    // Fenced code block
    const fenceMatch = line.match(/^ {0,3}(`{3,}|~{3,})(.*)$/);
    if (fenceMatch) {
      const fence = fenceMatch[1];
      const lang = fenceMatch[2].trim();
      const codeLines: string[] = [];
      i += 1;
      while (i < lines.length) {
        const closeRe = new RegExp(`^ {0,3}${fence[0]}{${fence.length},}\\s*$`);
        if (closeRe.test(lines[i])) {
          i += 1;
          break;
        }
        codeLines.push(lines[i]);
        i += 1;
      }
      nodes.push({ type: "code", lang, code: codeLines.join("\n") });
      continue;
    }

    // Horizontal rule
    if (/^ {0,3}([-*_])(?:\s*\1){2,}\s*$/.test(trimmed)) {
      nodes.push({ type: "hr" });
      i += 1;
      continue;
    }

    // Heading
    const hMatch = line.match(/^ {0,3}(#{1,6})\s+(.+?)\s*#*$/);
    if (hMatch) {
      nodes.push({
        type: "heading",
        level: hMatch[1].length,
        text: hMatch[2].trim(),
      });
      i += 1;
      continue;
    }

    // Pipe table
    if (
      line.includes("|") &&
      i + 1 < lines.length &&
      isTableSeparatorLine(lines[i + 1])
    ) {
      const headers = splitTableLine(line);
      const rows: string[][] = [];
      i += 2;
      while (i < lines.length && lines[i].trim() && lines[i].includes("|")) {
        rows.push(splitTableLine(lines[i]));
        i += 1;
      }
      nodes.push({ type: "table", headers, rows });
      continue;
    }

    // Blockquote
    if (/^ {0,3}>\s?/.test(line)) {
      const bqLines: string[] = [];
      while (i < lines.length && /^ {0,3}>\s?/.test(lines[i])) {
        bqLines.push(lines[i].replace(/^ {0,3}>\s?/, ""));
        i += 1;
      }
      nodes.push({ type: "blockquote", lines: bqLines });
      continue;
    }

    // Unordered list
    if (/^ {0,4}[-*+]\s+/.test(line)) {
      const items: string[] = [];
      while (i < lines.length && /^ {0,4}[-*+]\s+/.test(lines[i])) {
        items.push(lines[i].replace(/^ {0,4}[-*+]\s+/, ""));
        i += 1;
      }
      nodes.push({ type: "ul", items });
      continue;
    }

    // Ordered list
    if (/^ {0,4}\d+[.)]\s+/.test(line)) {
      const items: string[] = [];
      while (i < lines.length && /^ {0,4}\d+[.)]\s+/.test(lines[i])) {
        items.push(lines[i].replace(/^ {0,4}\d+[.)]\s+/, ""));
        i += 1;
      }
      nodes.push({ type: "ol", items });
      continue;
    }

    // Paragraph (gather consecutive plain lines)
    const pLines: string[] = [line.trim()];
    i += 1;
    while (i < lines.length) {
      const next = lines[i];
      const nextTrim = next.trim();
      if (
        !nextTrim ||
        /^ {0,3}(`{3,}|~{3,})/.test(next) ||
        /^ {0,3}#{1,6}\s+/.test(next) ||
        /^ {0,3}>\s?/.test(next) ||
        /^ {0,4}[-*+]\s+/.test(next) ||
        /^ {0,4}\d+[.)]\s+/.test(next) ||
        /^ {0,3}([-*_])(?:\s*\1){2,}\s*$/.test(nextTrim) ||
        (next.includes("|") &&
          i + 1 < lines.length &&
          isTableSeparatorLine(lines[i + 1]))
      ) {
        break;
      }
      pLines.push(nextTrim);
      i += 1;
    }
    nodes.push({ type: "paragraph", text: pLines.join(" ") });
  }

  return nodes;
}

const INLINE_TOKEN_RE =
  /(`[^`\n]+`|\*\*[^*\n]+\*\*|__[^_\n]+__|~~[^~\n]+~~|\*[^*\n]+\*|_[^_\n]+_|\[[^\]]+\]\(([^)\s]+)\))/g;

function renderInlineMarkdown(
  text: string,
  queryLower: string,
  onOpenUrl: (url: string) => void
): React.ReactNode {
  const out: React.ReactNode[] = [];
  let cursor = 0;
  let key = 0;
  INLINE_TOKEN_RE.lastIndex = 0;

  let match: RegExpExecArray | null;
  while ((match = INLINE_TOKEN_RE.exec(text)) !== null) {
    if (match.index > cursor) {
      out.push(
        <React.Fragment key={key++}>
          {renderHighlighted(text.slice(cursor, match.index), queryLower)}
        </React.Fragment>
      );
    }

    const token = match[0];
    if (token.startsWith("`") && token.endsWith("`")) {
      out.push(
        <code
          key={key++}
          className="px-1.5 py-0.5 rounded bg-[#151619] border border-[#2A2D36] text-[0.9em] font-mono text-[var(--accent)]"
        >
          {renderHighlighted(token.slice(1, -1), queryLower)}
        </code>
      );
    } else if (
      (token.startsWith("**") && token.endsWith("**")) ||
      (token.startsWith("__") && token.endsWith("__"))
    ) {
      out.push(
        <strong key={key++} className="font-semibold text-[#F1F3F5]">
          {renderHighlighted(token.slice(2, -2), queryLower)}
        </strong>
      );
    } else if (token.startsWith("~~") && token.endsWith("~~")) {
      out.push(
        <del key={key++} className="opacity-70">
          {renderHighlighted(token.slice(2, -2), queryLower)}
        </del>
      );
    } else if (
      (token.startsWith("*") && token.endsWith("*")) ||
      (token.startsWith("_") && token.endsWith("_"))
    ) {
      out.push(
        <em key={key++} className="italic">
          {renderHighlighted(token.slice(1, -1), queryLower)}
        </em>
      );
    } else if (token.startsWith("[")) {
      const closeBracket = token.indexOf("](");
      const label = closeBracket > 0 ? token.slice(1, closeBracket) : token;
      const href = match[2] ?? "";
      if (href.startsWith("https://") || href.startsWith("http://")) {
        out.push(
          <button
            key={key++}
            type="button"
            onClick={() => onOpenUrl(href)}
            title={href}
            className="text-[var(--accent)] hover:underline cursor-pointer inline font-medium"
          >
            {renderHighlighted(label, queryLower)}
          </button>
        );
      } else {
        out.push(
          <React.Fragment key={key++}>
            {renderHighlighted(label, queryLower)}
          </React.Fragment>
        );
      }
    }

    cursor = match.index + token.length;
  }

  if (cursor < text.length) {
    out.push(
      <React.Fragment key={key++}>
        {renderHighlighted(text.slice(cursor), queryLower)}
      </React.Fragment>
    );
  }

  return out;
}

function mdNodeMatches(node: MdNode, q: string): boolean {
  if (!q) return true;
  switch (node.type) {
    case "heading":
    case "paragraph":
      return node.text.toLowerCase().includes(q);
    case "code":
      return node.code.toLowerCase().includes(q) || node.lang.toLowerCase().includes(q);
    case "blockquote":
      return node.lines.some((l) => l.toLowerCase().includes(q));
    case "ul":
    case "ol":
      return node.items.some((it) => it.toLowerCase().includes(q));
    case "table":
      return (
        node.headers.some((h) => h.toLowerCase().includes(q)) ||
        node.rows.some((r) => r.some((c) => c.toLowerCase().includes(q)))
      );
    case "hr":
      return false;
  }
}

// ---------------------------------------------------------------------------
// Spreadsheet View
// ---------------------------------------------------------------------------

const SpreadsheetView: React.FC<{
  sheets: DocSheet[];
  activeSheetIdx: number;
  onSelectSheet: (idx: number) => void;
  queryLower: string;
}> = ({ sheets, activeSheetIdx, onSelectSheet, queryLower }) => {
  const sheet = sheets[activeSheetIdx] ?? sheets[0];

  const { headers, bodyRows, colCount } = useMemo(() => {
    if (!sheet || sheet.rows.length === 0) {
      return {
        headers: [] as string[],
        bodyRows: [] as Array<{ cells: string[]; rowNum: number }>,
        colCount: 0,
      };
    }
    const maxCols = sheet.rows.reduce((m, r) => Math.max(m, r.length), 0);
    const headerRow = sheet.rows[0] ?? [];
    const indexed = sheet.rows
      .slice(1)
      .map((cells, i) => ({ cells, rowNum: i + 2 }));
    const filtered = queryLower
      ? indexed.filter((r) =>
          r.cells.some((cell) => cell.toLowerCase().includes(queryLower))
        )
      : indexed;
    return { headers: headerRow, bodyRows: filtered, colCount: maxCols };
  }, [queryLower, sheet]);

  if (!sheet) {
    return (
      <div className="h-full flex items-center justify-center text-[13px] text-[#8B93A4]">
        This spreadsheet has no readable sheets.
      </div>
    );
  }

  return (
    <div className="h-full flex flex-col min-h-0">
      {/* Multi-sheet tab bar & stats */}
      <div className="shrink-0 px-4 py-2 border-b border-[#2A2D36] bg-[#151619]/60 flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-1.5 overflow-x-auto min-w-0 pb-0.5">
          {sheets.map((s, idx) => {
            const active = idx === activeSheetIdx;
            return (
              <button
                key={`${s.name}-${idx}`}
                type="button"
                onClick={() => onSelectSheet(idx)}
                className={`px-3 py-1.5 rounded-lg text-[12px] font-medium whitespace-nowrap flex items-center gap-1.5 cursor-pointer border transition-colors ${
                  active
                    ? "bg-[var(--accent-soft)] border-[var(--accent)]/40 text-[var(--accent)]"
                    : "bg-[#1E2026] hover:bg-[#252831] border-[#2A2D36] text-[#D1D5DB]"
                }`}
              >
                <span className="truncate max-w-[160px]">{s.name}</span>
                <span className="text-[10px] opacity-75 tabular-nums">
                  {s.totalRows.toLocaleString()}
                </span>
              </button>
            );
          })}
        </div>

        <div className="flex items-center gap-2 shrink-0 text-[11px] text-[#8B93A4] tabular-nums">
          <span>
            {queryLower
              ? `${bodyRows.length.toLocaleString()} matching rows`
              : `${sheet.totalRows.toLocaleString()} rows · ${colCount} cols`}
          </span>
          {sheet.truncated && (
            <span className="px-2 py-0.5 rounded-md bg-amber-500/15 border border-amber-500/30 text-amber-400 font-medium">
              Truncated preview
            </span>
          )}
        </div>
      </div>

      {/* Grid */}
      {sheet.rows.length === 0 ? (
        <div className="flex-1 flex items-center justify-center text-[13px] text-[#8B93A4]">
          Sheet &ldquo;{sheet.name}&rdquo; is empty.
        </div>
      ) : (
        <div className="flex-1 overflow-auto min-h-0 bg-[#151619]/50">
          <table className="w-max min-w-full border-collapse text-[12px] select-text">
            <thead>
              <tr>
                <th className="sticky top-0 left-0 z-20 w-11 px-2 py-2 bg-[#1B1D22] border-b border-r border-[#2A2D36] text-center text-[10px] font-semibold text-[#7C8494] tabular-nums">
                  #
                </th>
                {Array.from({ length: colCount }).map((_, cIdx) => {
                  const rawHeader = headers[cIdx] ?? "";
                  return (
                    <th
                      key={cIdx}
                      className="sticky top-0 z-10 px-3 py-2 bg-[#1B1D22] border-b border-r border-[#2A2D36] text-left font-semibold text-[#F1F3F5] whitespace-nowrap max-w-[320px] truncate"
                      title={rawHeader}
                    >
                      {rawHeader ? (
                        renderHighlighted(rawHeader, queryLower)
                      ) : (
                        <span className="text-[#7C8494] font-normal">
                          Col {cIdx + 1}
                        </span>
                      )}
                    </th>
                  );
                })}
              </tr>
            </thead>
            <tbody>
              {bodyRows.length === 0 ? (
                <tr>
                  <td
                    colSpan={colCount + 1}
                    className="px-4 py-8 text-center text-[12px] text-[#8B93A4]"
                  >
                    No rows match &ldquo;{queryLower}&rdquo;.
                  </td>
                </tr>
              ) : (
                bodyRows.map((row) => (
                  <tr
                    key={row.rowNum}
                    className="hover:bg-white/[0.03] transition-colors"
                  >
                    <td className="sticky left-0 z-[5] px-2 py-1.5 bg-[#1B1D22] border-b border-r border-[#2A2D36] text-center text-[11px] text-[#7C8494] tabular-nums">
                      {row.rowNum}
                    </td>
                    {Array.from({ length: colCount }).map((_, cIdx) => {
                      const val = row.cells[cIdx] ?? "";
                      return (
                        <td
                          key={cIdx}
                          className="px-3 py-1.5 border-b border-r border-[#2A2D36]/70 text-[#D1D5DB] tabular-nums max-w-[360px] break-words align-top"
                        >
                          {val ? renderHighlighted(val, queryLower) : ""}
                        </td>
                      );
                    })}
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
};

// ---------------------------------------------------------------------------
// DOCX View
// ---------------------------------------------------------------------------

const DocxView: React.FC<{
  blocks: DocBlock[];
  queryLower: string;
}> = ({ blocks, queryLower }) => {
  const visibleBlocks = useMemo(() => {
    if (!queryLower) return blocks;
    return blocks.filter((b) => {
      if (b.kind === "table" && b.rows) {
        return b.rows.some((r) =>
          r.some((cell) => cell.toLowerCase().includes(queryLower))
        );
      }
      return (b.text ?? "").toLowerCase().includes(queryLower);
    });
  }, [blocks, queryLower]);

  if (blocks.length === 0) {
    return (
      <div className="h-full flex items-center justify-center text-[13px] text-[#8B93A4]">
        No readable text or tables found in this document.
      </div>
    );
  }

  return (
    <div className="h-full overflow-y-auto p-4 sm:p-6">
      <article className="max-w-4xl mx-auto rounded-2xl bg-[#1E2026] border border-[#2A2D36] px-6 sm:px-10 py-8 space-y-4 select-text shadow-sm">
        {visibleBlocks.length === 0 ? (
          <div className="py-10 text-center text-[13px] text-[#8B93A4]">
            No sections match &ldquo;{queryLower}&rdquo;.
          </div>
        ) : (
          visibleBlocks.map((block, idx) => {
            if (block.kind === "h1") {
              return (
                <h1
                  key={idx}
                  className="text-[24px] leading-tight font-bold text-[#F1F3F5] pb-2 border-b border-[#2A2D36] mt-2 first:mt-0"
                >
                  {renderHighlighted(block.text ?? "", queryLower)}
                </h1>
              );
            }
            if (block.kind === "h2") {
              return (
                <h2
                  key={idx}
                  className="text-[19px] leading-snug font-semibold text-[#F1F3F5] pt-3 first:pt-0"
                >
                  {renderHighlighted(block.text ?? "", queryLower)}
                </h2>
              );
            }
            if (block.kind === "h3") {
              return (
                <h3
                  key={idx}
                  className="text-[15.5px] leading-snug font-semibold text-[#E5E7EB] pt-2 first:pt-0"
                >
                  {renderHighlighted(block.text ?? "", queryLower)}
                </h3>
              );
            }
            if (block.kind === "bullet") {
              return (
                <div
                  key={idx}
                  className="flex items-start gap-2.5 pl-2 text-[14px] leading-[1.7] text-[#D1D5DB]"
                >
                  <span className="mt-2.5 w-1.5 h-1.5 rounded-full bg-[var(--accent)] shrink-0" />
                  <p className="flex-1 whitespace-pre-wrap break-words">
                    {renderHighlighted(block.text ?? "", queryLower)}
                  </p>
                </div>
              );
            }
            if (block.kind === "table" && block.rows && block.rows.length > 0) {
              const colCount = block.rows.reduce((m, r) => Math.max(m, r.length), 0);
              const headerRow = block.rows[0];
              const bodyRows = block.rows.slice(1);
              return (
                <div
                  key={idx}
                  className="my-4 overflow-x-auto rounded-xl border border-[#2A2D36]"
                >
                  <table className="w-full border-collapse text-[13px] tabular-nums">
                    <thead>
                      <tr className="bg-[#151619]/70">
                        {Array.from({ length: colCount }).map((_, cIdx) => (
                          <th
                            key={cIdx}
                            className="px-3.5 py-2.5 text-left font-semibold text-[#F1F3F5] border-b border-r last:border-r-0 border-[#2A2D36] whitespace-pre-wrap align-top"
                          >
                            {renderHighlighted(headerRow[cIdx] ?? "", queryLower)}
                          </th>
                        ))}
                      </tr>
                    </thead>
                    <tbody>
                      {bodyRows.map((row, rIdx) => (
                        <tr
                          key={rIdx}
                          className="hover:bg-white/[0.03] border-b last:border-b-0 border-[#2A2D36]/70"
                        >
                          {Array.from({ length: colCount }).map((_, cIdx) => (
                            <td
                              key={cIdx}
                              className="px-3.5 py-2 text-[#D1D5DB] border-r last:border-r-0 border-[#2A2D36]/70 whitespace-pre-wrap align-top break-words"
                            >
                              {renderHighlighted(row[cIdx] ?? "", queryLower)}
                            </td>
                          ))}
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              );
            }
            return (
              <p
                key={idx}
                className="text-[14px] leading-[1.75] text-[#D1D5DB] whitespace-pre-wrap break-words"
              >
                {renderHighlighted(block.text ?? "", queryLower)}
              </p>
            );
          })
        )}
      </article>
    </div>
  );
};

// ---------------------------------------------------------------------------
// PPTX View
// ---------------------------------------------------------------------------

const PptxView: React.FC<{
  slides: DocSlide[];
  queryLower: string;
}> = ({ slides, queryLower }) => {
  const visibleSlides = useMemo(() => {
    if (!queryLower) return slides;
    return slides.filter(
      (s) =>
        s.title.toLowerCase().includes(queryLower) ||
        s.lines.some((l) => l.toLowerCase().includes(queryLower))
    );
  }, [queryLower, slides]);

  if (slides.length === 0) {
    return (
      <div className="h-full flex items-center justify-center text-[13px] text-[#8B93A4]">
        No slides found in this presentation.
      </div>
    );
  }

  return (
    <div className="h-full overflow-y-auto p-4 sm:p-6">
      <div className="max-w-4xl mx-auto space-y-4 select-text">
        {visibleSlides.length === 0 ? (
          <div className="py-10 text-center text-[13px] text-[#8B93A4]">
            No slides match &ldquo;{queryLower}&rdquo;.
          </div>
        ) : (
          visibleSlides.map((slide) => (
            <section
              key={slide.number}
              className="rounded-2xl bg-[#1E2026] border border-[#2A2D36] overflow-hidden shadow-sm"
            >
              <div className="px-5 py-3.5 bg-[#151619]/60 border-b border-[#2A2D36] flex items-center gap-3">
                <span className="px-2 py-0.5 rounded-md bg-[var(--accent-soft)] border border-[var(--accent)]/30 text-[var(--accent)] text-[11px] font-semibold tabular-nums shrink-0">
                  Slide {slide.number}
                </span>
                <h2 className="text-[16px] font-semibold text-[#F1F3F5] break-words">
                  {renderHighlighted(slide.title, queryLower)}
                </h2>
              </div>

              <div className="px-6 py-5 space-y-2.5">
                {slide.lines.length === 0 ? (
                  <p className="text-[12.5px] italic text-[#7C8494]">
                    (No body text on this slide)
                  </p>
                ) : (
                  slide.lines.map((line, lIdx) => (
                    <div
                      key={lIdx}
                      className="flex items-start gap-2.5 text-[14px] leading-[1.65] text-[#D1D5DB]"
                    >
                      <span className="mt-2.5 w-1.5 h-1.5 rounded-full bg-[var(--accent)] shrink-0" />
                      <p className="flex-1 whitespace-pre-wrap break-words">
                        {renderHighlighted(line, queryLower)}
                      </p>
                    </div>
                  ))
                )}
              </div>
            </section>
          ))
        )}
      </div>
    </div>
  );
};

// ---------------------------------------------------------------------------
// Markdown / Text View
// ---------------------------------------------------------------------------

const MarkdownView: React.FC<{
  text: string;
  rawMode: boolean;
  queryLower: string;
  onOpenUrl: (url: string) => void;
}> = ({ text, rawMode, queryLower, onOpenUrl }) => {
  const nodes = useMemo(() => (rawMode ? [] : parseMarkdown(text)), [rawMode, text]);
  const visibleNodes = useMemo(
    () => (queryLower ? nodes.filter((n) => mdNodeMatches(n, queryLower)) : nodes),
    [nodes, queryLower]
  );

  if (rawMode) {
    return (
      <div className="h-full overflow-auto p-4 sm:p-6">
        <pre className="max-w-5xl mx-auto p-5 rounded-2xl bg-[#151619] border border-[#2A2D36] text-[12.5px] leading-relaxed font-mono text-[#D1D5DB] whitespace-pre-wrap break-words select-text">
          {renderHighlighted(text, queryLower)}
        </pre>
      </div>
    );
  }

  return (
    <div className="h-full overflow-y-auto p-4 sm:p-6">
      <article className="max-w-4xl mx-auto rounded-2xl bg-[#1E2026] border border-[#2A2D36] px-6 sm:px-10 py-8 space-y-4 select-text shadow-sm">
        {visibleNodes.length === 0 ? (
          <div className="py-10 text-center text-[13px] text-[#8B93A4]">
            {queryLower
              ? `No blocks match "${queryLower}".`
              : "This document is empty."}
          </div>
        ) : (
          visibleNodes.map((node, idx) => {
            if (node.type === "hr") {
              return <hr key={idx} className="border-[#2A2D36] my-5" />;
            }
            if (node.type === "heading") {
              if (node.level === 1) {
                return (
                  <h1
                    key={idx}
                    className="text-[24px] leading-tight font-bold text-[#F1F3F5] pb-2 border-b border-[#2A2D36] mt-2 first:mt-0"
                  >
                    {renderInlineMarkdown(node.text, queryLower, onOpenUrl)}
                  </h1>
                );
              }
              if (node.level === 2) {
                return (
                  <h2
                    key={idx}
                    className="text-[19px] leading-snug font-semibold text-[#F1F3F5] pt-3 first:pt-0"
                  >
                    {renderInlineMarkdown(node.text, queryLower, onOpenUrl)}
                  </h2>
                );
              }
              return (
                <h3
                  key={idx}
                  className="text-[15.5px] leading-snug font-semibold text-[#E5E7EB] pt-2 first:pt-0"
                >
                  {renderInlineMarkdown(node.text, queryLower, onOpenUrl)}
                </h3>
              );
            }
            if (node.type === "code") {
              return (
                <div
                  key={idx}
                  className="rounded-xl overflow-hidden border border-[#2A2D36] bg-[#151619]"
                >
                  {node.lang && (
                    <div className="px-3.5 py-1.5 border-b border-[#2A2D36] text-[10.5px] font-mono uppercase tracking-wider text-[#8B93A4]">
                      {node.lang}
                    </div>
                  )}
                  <pre className="p-4 overflow-x-auto text-[12.5px] leading-relaxed font-mono text-[#E5E7EB]">
                    <code>{renderHighlighted(node.code, queryLower)}</code>
                  </pre>
                </div>
              );
            }
            if (node.type === "blockquote") {
              return (
                <blockquote
                  key={idx}
                  className="border-l-2 border-[var(--accent)] pl-4 py-1 text-[14px] leading-[1.7] text-[#9CA3AF] italic space-y-1"
                >
                  {node.lines.map((l, lIdx) => (
                    <p key={lIdx}>
                      {renderInlineMarkdown(l, queryLower, onOpenUrl)}
                    </p>
                  ))}
                </blockquote>
              );
            }
            if (node.type === "ul") {
              return (
                <ul key={idx} className="space-y-1.5 pl-2">
                  {node.items.map((item, iIdx) => (
                    <li
                      key={iIdx}
                      className="flex items-start gap-2.5 text-[14px] leading-[1.7] text-[#D1D5DB]"
                    >
                      <span className="mt-2.5 w-1.5 h-1.5 rounded-full bg-[var(--accent)] shrink-0" />
                      <span className="flex-1">
                        {renderInlineMarkdown(item, queryLower, onOpenUrl)}
                      </span>
                    </li>
                  ))}
                </ul>
              );
            }
            if (node.type === "ol") {
              return (
                <ol key={idx} className="space-y-1.5 pl-2">
                  {node.items.map((item, iIdx) => (
                    <li
                      key={iIdx}
                      className="flex items-start gap-2.5 text-[14px] leading-[1.7] text-[#D1D5DB]"
                    >
                      <span className="text-[var(--accent)] font-mono text-[12.5px] mt-0.5 min-w-[1.25rem] tabular-nums shrink-0">
                        {iIdx + 1}.
                      </span>
                      <span className="flex-1">
                        {renderInlineMarkdown(item, queryLower, onOpenUrl)}
                      </span>
                    </li>
                  ))}
                </ol>
              );
            }
            if (node.type === "table") {
              const colCount = Math.max(
                node.headers.length,
                ...node.rows.map((r) => r.length)
              );
              return (
                <div
                  key={idx}
                  className="my-4 overflow-x-auto rounded-xl border border-[#2A2D36]"
                >
                  <table className="w-full border-collapse text-[13px] tabular-nums">
                    <thead>
                      <tr className="bg-[#151619]/70">
                        {Array.from({ length: colCount }).map((_, cIdx) => (
                          <th
                            key={cIdx}
                            className="px-3.5 py-2 text-left font-semibold text-[#F1F3F5] border-b border-r last:border-r-0 border-[#2A2D36]"
                          >
                            {renderInlineMarkdown(
                              node.headers[cIdx] ?? "",
                              queryLower,
                              onOpenUrl
                            )}
                          </th>
                        ))}
                      </tr>
                    </thead>
                    <tbody>
                      {node.rows.map((row, rIdx) => (
                        <tr
                          key={rIdx}
                          className="border-b last:border-b-0 border-[#2A2D36]/70 hover:bg-white/[0.03]"
                        >
                          {Array.from({ length: colCount }).map((_, cIdx) => (
                            <td
                              key={cIdx}
                              className="px-3.5 py-2 text-[#D1D5DB] border-r last:border-r-0 border-[#2A2D36]/70 align-top"
                            >
                              {renderInlineMarkdown(
                                row[cIdx] ?? "",
                                queryLower,
                                onOpenUrl
                              )}
                            </td>
                          ))}
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              );
            }
            return (
              <p
                key={idx}
                className="text-[14px] leading-[1.75] text-[#D1D5DB] break-words"
              >
                {renderInlineMarkdown(node.text, queryLower, onOpenUrl)}
              </p>
            );
          })
        )}
      </article>
    </div>
  );
};

// ---------------------------------------------------------------------------
// Main Modal Component
// ---------------------------------------------------------------------------

export const DocumentViewerModal: React.FC<DocumentViewerModalProps> = ({
  target,
  onClose,
  onNotify,
}) => {
  const isPdf = isPdfPath(target.name);
  const formatMeta = useMemo(() => getFormatMeta(target.name), [target.name]);
  const HeaderIcon = formatMeta.Icon;

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [doc, setDoc] = useState<DocumentContent | null>(null);
  const [pdfUrl, setPdfUrl] = useState<string | null>(null);
  const [pdfSizeBytes, setPdfSizeBytes] = useState<number>(0);

  const [searchQuery, setSearchQuery] = useState("");
  const [activeSheetIdx, setActiveSheetIdx] = useState(0);
  const [mdRawMode, setMdRawMode] = useState(false);
  const [openingExternal, setOpeningExternal] = useState(false);

  const searchInputRef = useRef<HTMLInputElement | null>(null);

  const targetKey =
    target.mode === "local"
      ? `local:${target.path}`
      : `archive:${target.archivePath}::${target.entryPath}::${target.password ?? ""}`;

  // Load document content or PDF Blob URL
  useEffect(() => {
    let cancelled = false;
    let objectUrlToRevoke: string | null = null;

    setLoading(true);
    setError(null);
    setDoc(null);
    setPdfUrl(null);
    setPdfSizeBytes(0);
    setSearchQuery("");
    setActiveSheetIdx(0);
    setMdRawMode(false);

    if (isPdf) {
      const promise =
        target.mode === "local"
          ? api.readPdfBytes(target.path)
          : api.readArchivePdfBytes(
              target.archivePath,
              target.entryPath,
              target.password ?? null
            );

      void promise
        .then((bytes) => {
          if (cancelled) return;
          const arr = new Uint8Array(bytes);
          const blob = new Blob([arr], { type: "application/pdf" });
          objectUrlToRevoke = URL.createObjectURL(blob);
          setPdfSizeBytes(arr.byteLength);
          setPdfUrl(objectUrlToRevoke);
        })
        .catch((err) => {
          if (!cancelled) {
            setError(String(err));
          }
        })
        .finally(() => {
          if (!cancelled) {
            setLoading(false);
          }
        });
    } else {
      const promise =
        target.mode === "local"
          ? api.parseDocument(target.path)
          : api.parseArchiveDocument(
              target.archivePath,
              target.entryPath,
              target.password ?? null
            );

      void promise
        .then((content) => {
          if (cancelled) return;
          if (!content.ok) {
            setError(content.error ?? "Failed to parse document");
          } else {
            setDoc(content);
          }
        })
        .catch((err) => {
          if (!cancelled) {
            setError(String(err));
          }
        })
        .finally(() => {
          if (!cancelled) {
            setLoading(false);
          }
        });
    }

    return () => {
      cancelled = true;
      if (objectUrlToRevoke) {
        URL.revokeObjectURL(objectUrlToRevoke);
      }
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [targetKey, isPdf]);

  // Capture Esc (close) and Ctrl+F (focus document search for non-PDF)
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.preventDefault();
        e.stopPropagation();
        onClose();
        return;
      }
      if (!isPdf && (e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "f") {
        e.preventDefault();
        e.stopPropagation();
        searchInputRef.current?.focus();
        searchInputRef.current?.select();
      }
    };
    window.addEventListener("keydown", onKeyDown, true);
    return () => window.removeEventListener("keydown", onKeyDown, true);
  }, [isPdf, onClose]);

  const queryLower = searchQuery.trim().toLowerCase();

  const matchCount = useMemo(() => {
    if (!queryLower || !doc) return 0;
    if (doc.kind === "docx") {
      return doc.blocks.reduce((sum, b) => {
        if (b.kind === "table" && b.rows) {
          return (
            sum +
            b.rows.reduce(
              (rSum, r) =>
                rSum +
                r.reduce((cSum, cell) => cSum + countOccurrences(cell, queryLower), 0),
              0
            )
          );
        }
        return sum + countOccurrences(b.text ?? "", queryLower);
      }, 0);
    }
    if (doc.kind === "spreadsheet") {
      const sheet = doc.sheets[activeSheetIdx] ?? doc.sheets[0];
      if (!sheet) return 0;
      return sheet.rows.reduce(
        (rSum, r) =>
          rSum +
          r.reduce((cSum, cell) => cSum + countOccurrences(cell, queryLower), 0),
        0
      );
    }
    if (doc.kind === "pptx") {
      return doc.slides.reduce(
        (sum, s) =>
          sum +
          countOccurrences(s.title, queryLower) +
          s.lines.reduce((lSum, l) => lSum + countOccurrences(l, queryLower), 0),
        0
      );
    }
    return countOccurrences(doc.text ?? "", queryLower);
  }, [activeSheetIdx, doc, queryLower]);

  const handleOpenExternal = async () => {
    setOpeningExternal(true);
    try {
      if (target.mode === "local") {
        await api.openDocumentDefaultApp({ path: target.path });
      } else {
        await api.openDocumentDefaultApp({
          archivePath: target.archivePath,
          entryPath: target.entryPath,
          password: target.password ?? null,
        });
      }
    } catch (err) {
      onNotify(String(err), true);
    } finally {
      setOpeningExternal(false);
    }
  };

  const handleOpenUrl = (url: string) => {
    void api.openExternalUrl(url).catch((err) => onNotify(String(err), true));
  };

  const subtitle =
    target.mode === "archive"
      ? `Inside ${getBaseName(target.archivePath)} · ${target.entryPath}`
      : target.path;

  return (
    <div
      className="fixed inset-0 z-50 bg-black/65 backdrop-blur-[2px] flex items-center justify-center p-2.5 sm:p-5 rz-fade-in"
      onClick={onClose}
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-label={target.name}
        onClick={(e) => e.stopPropagation()}
        className="w-full max-w-6xl h-[90vh] bg-[#1B1D22] border border-[#2A2D36] rounded-2xl shadow-2xl flex flex-col overflow-hidden rz-pop-in"
      >
        {/* Header */}
        <header className="shrink-0 px-4 py-3 border-b border-[#2A2D36] flex flex-wrap items-center justify-between gap-3 bg-[#1B1D22]">
          <div className="flex items-center gap-3 min-w-0 flex-1">
            <div
              className={`w-9 h-9 rounded-xl border flex items-center justify-center shrink-0 ${formatMeta.tone}`}
            >
              <HeaderIcon className="w-4.5 h-4.5" />
            </div>
            <div className="min-w-0">
              <div className="flex items-center gap-2 min-w-0">
                <h2
                  className="text-[14px] font-semibold text-[#F1F3F5] truncate"
                  title={target.name}
                >
                  {target.name}
                </h2>
                <span
                  className={`px-1.5 py-0.5 rounded border text-[10px] font-semibold tracking-wide shrink-0 ${formatMeta.tone}`}
                >
                  {formatMeta.badge}
                  {isPdf && pdfSizeBytes > 0 ? ` · ${formatBytes(pdfSizeBytes)}` : ""}
                </span>
              </div>
              <p
                className="text-[11px] text-[#8B93A4] truncate"
                title={subtitle}
              >
                {subtitle}
              </p>
            </div>
          </div>

          <div className="flex items-center gap-2 shrink-0 flex-wrap justify-end">
            {/* Markdown Rendered / Raw toggle */}
            {!isPdf && doc?.kind === "markdown" && (
              <div className="flex items-center bg-[#151619] border border-[#2A2D36] rounded-xl p-0.5">
                <button
                  type="button"
                  onClick={() => setMdRawMode(false)}
                  className={`px-2.5 py-1 rounded-lg text-[11.5px] font-medium flex items-center gap-1 cursor-pointer transition-colors ${
                    !mdRawMode
                      ? "bg-[var(--accent-soft)] text-[var(--accent)]"
                      : "text-[#8B93A4] hover:text-white"
                  }`}
                >
                  <Eye className="w-3 h-3" />
                  Rendered
                </button>
                <button
                  type="button"
                  onClick={() => setMdRawMode(true)}
                  className={`px-2.5 py-1 rounded-lg text-[11.5px] font-medium flex items-center gap-1 cursor-pointer transition-colors ${
                    mdRawMode
                      ? "bg-[var(--accent-soft)] text-[var(--accent)]"
                      : "text-[#8B93A4] hover:text-white"
                  }`}
                >
                  <Code2 className="w-3 h-3" />
                  Raw
                </button>
              </div>
            )}

            {/* Instant search bar (non-PDF; PDF uses native Edge Ctrl+F inside iframe) */}
            {!isPdf && (
              <div className="relative w-44 sm:w-56">
                <Search className="w-3.5 h-3.5 text-[#7C8494] absolute left-2.5 top-1/2 -translate-y-1/2 pointer-events-none" />
                <input
                  ref={searchInputRef}
                  type="text"
                  value={searchQuery}
                  onChange={(e) => setSearchQuery(e.target.value)}
                  placeholder="Search (Ctrl+F)..."
                  className="w-full bg-[#151619] border border-[#2A2D36] focus:border-[var(--accent)] rounded-xl pl-8 pr-14 py-1.5 text-[12px] text-[#F1F3F5] outline-none"
                />
                {searchQuery && (
                  <div className="absolute right-2 top-1/2 -translate-y-1/2 flex items-center gap-1">
                    <span className="text-[10px] text-[#8B93A4] tabular-nums">
                      {matchCount}
                    </span>
                    <button
                      type="button"
                      onClick={() => setSearchQuery("")}
                      aria-label="Clear search"
                      className="text-[#7C8494] hover:text-white cursor-pointer"
                    >
                      <X className="w-3.5 h-3.5" />
                    </button>
                  </div>
                )}
              </div>
            )}

            <button
              type="button"
              disabled={openingExternal}
              onClick={() => void handleOpenExternal()}
              className="px-3 py-1.5 rounded-xl bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[12px] font-medium text-[#E5E7EB] flex items-center gap-1.5 whitespace-nowrap cursor-pointer disabled:opacity-50"
            >
              <ExternalLink className="w-3.5 h-3.5 text-[var(--accent)]" />
              {openingExternal ? "Opening..." : "Open in Default App"}
            </button>

            <button
              type="button"
              onClick={onClose}
              title="Close (Esc)"
              aria-label="Close document viewer"
              className="p-1.5 rounded-xl bg-[#1E2026] hover:bg-[#252831] border border-[#2A2D36] text-[#8B93A4] hover:text-white cursor-pointer"
            >
              <X className="w-4 h-4" />
            </button>
          </div>
        </header>

        {/* Body */}
        <div className="flex-1 min-h-0 overflow-hidden bg-[#151619]">
          {loading ? (
            <div className="h-full flex flex-col items-center justify-center gap-3 text-[#8B93A4]">
              <Loader2 className="w-6 h-6 animate-spin text-[var(--accent)]" />
              <span className="text-[13px]">
                {isPdf ? "Loading PDF viewer..." : "Parsing document..."}
              </span>
            </div>
          ) : error ? (
            <div className="h-full flex items-center justify-center p-6">
              <div className="max-w-md w-full rounded-2xl bg-[#1E2026] border border-red-500/30 p-6 text-center space-y-3">
                <div className="w-10 h-10 rounded-xl bg-red-500/15 border border-red-500/25 flex items-center justify-center mx-auto">
                  <AlertCircle className="w-5 h-5 text-red-400" />
                </div>
                <h3 className="text-[14px] font-semibold text-[#F1F3F5]">
                  Unable to open document
                </h3>
                <p className="text-[12.5px] text-[#8B93A4] break-words">
                  {error}
                </p>
                <div className="pt-2 flex items-center justify-center gap-2">
                  <button
                    type="button"
                    onClick={() => void handleOpenExternal()}
                    className="px-3.5 py-2 rounded-xl bg-[var(--accent)] hover:bg-[var(--accent-hover)] text-[#151619] text-[12px] font-semibold flex items-center gap-1.5 cursor-pointer"
                  >
                    <ExternalLink className="w-3.5 h-3.5" />
                    Open in Default App
                  </button>
                  <button
                    type="button"
                    onClick={onClose}
                    className="px-3.5 py-2 rounded-xl bg-[#151619] hover:bg-[#252831] border border-[#2A2D36] text-[12px] text-[#D1D5DB] cursor-pointer"
                  >
                    Close
                  </button>
                </div>
              </div>
            </div>
          ) : isPdf && pdfUrl ? (
            <iframe
              src={pdfUrl}
              title={target.name}
              className="w-full h-full border-0 bg-white"
            />
          ) : doc?.kind === "docx" ? (
            <DocxView blocks={doc.blocks} queryLower={queryLower} />
          ) : doc?.kind === "spreadsheet" ? (
            <SpreadsheetView
              sheets={doc.sheets}
              activeSheetIdx={activeSheetIdx}
              onSelectSheet={setActiveSheetIdx}
              queryLower={queryLower}
            />
          ) : doc?.kind === "pptx" ? (
            <PptxView slides={doc.slides} queryLower={queryLower} />
          ) : doc?.kind === "markdown" ? (
            <MarkdownView
              text={doc.text ?? ""}
              rawMode={mdRawMode}
              queryLower={queryLower}
              onOpenUrl={handleOpenUrl}
            />
          ) : doc?.kind === "text" ? (
            <div className="h-full overflow-auto p-4 sm:p-6">
              <pre className="max-w-5xl mx-auto p-5 rounded-2xl bg-[#1E2026] border border-[#2A2D36] text-[12.5px] leading-relaxed font-mono text-[#D1D5DB] whitespace-pre-wrap break-words select-text">
                {renderHighlighted(doc.text ?? "", queryLower)}
              </pre>
            </div>
          ) : null}
        </div>
      </div>
    </div>
  );
};
