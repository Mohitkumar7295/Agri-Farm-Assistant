"use client";

import React from "react";

function renderInline(text: string): React.ReactNode[] {
  const parts: React.ReactNode[] = [];
  const tokenRegex = /(\*\*[^*]+\*\*|\*[^*\n]+\*|`[^`]+`)/g;
  let lastIndex = 0;
  let match: RegExpExecArray | null;
  let key = 0;

  while ((match = tokenRegex.exec(text)) !== null) {
    if (match.index > lastIndex) {
      parts.push(text.slice(lastIndex, match.index));
    }
    const token = match[0];
    if (token.startsWith("**") && token.endsWith("**")) {
      parts.push(
        <strong key={key++} className="font-semibold text-slate-900">
          {token.slice(2, -2)}
        </strong>
      );
    } else if (token.startsWith("*") && token.endsWith("*")) {
      parts.push(
        <em key={key++} className="italic text-slate-800">
          {token.slice(1, -1)}
        </em>
      );
    } else if (token.startsWith("`") && token.endsWith("`")) {
      parts.push(
        <code
          key={key++}
          className="px-1.5 py-0.5 rounded bg-emerald-50 text-[#0F5132] font-mono text-[11px] border border-emerald-200/70"
        >
          {token.slice(1, -1)}
        </code>
      );
    }
    lastIndex = tokenRegex.lastIndex;
  }

  if (lastIndex < text.length) {
    parts.push(text.slice(lastIndex));
  }
  return parts;
}

export function FormattedAiResponse({ text }: { text: string }) {
  if (!text) return null;

  const lines = text.replace(/\r\n/g, "\n").split("\n");
  const blocks: React.ReactNode[] = [];
  let i = 0;
  let blockKey = 0;

  while (i < lines.length) {
    const trimmed = lines[i].trim();

    if (!trimmed) {
      i++;
      continue;
    }

    // Horizontal rule
    if (/^(-{3,}|\*{3,})$/.test(trimmed)) {
      blocks.push(<hr key={blockKey++} className="my-2.5 border-slate-200/80" />);
      i++;
      continue;
    }

    // Headings (###, ####, ##, #)
    const headingMatch = trimmed.match(/^(#{1,4})\s+(.+)$/);
    if (headingMatch) {
      const level = headingMatch[1].length;
      const headingText = headingMatch[2];
      const cls =
        level <= 2
          ? "text-sm sm:text-base font-bold text-[#0F5132] mt-2.5 mb-1"
          : level === 3
          ? "text-xs sm:text-sm font-bold text-[#0F5132] mt-2.5 mb-1"
          : "text-xs sm:text-[13px] font-bold text-slate-900 mt-2 mb-1";
      blocks.push(
        <div key={blockKey++} className={cls}>
          {renderInline(headingText)}
        </div>
      );
      i++;
      continue;
    }

    // Markdown table
    if (trimmed.startsWith("|") && i + 1 < lines.length && lines[i + 1].trim().startsWith("|")) {
      const tableLines: string[] = [];
      while (i < lines.length && lines[i].trim().startsWith("|")) {
        tableLines.push(lines[i].trim());
        i++;
      }
      const rows = tableLines
        .filter((l) => !/^\|[\s:-]+\|/.test(l))
        .map((l) =>
          l
            .replace(/^\|/, "")
            .replace(/\|$/, "")
            .split("|")
            .map((c) => c.trim())
        );

      if (rows.length > 0) {
        const [header, ...bodyRows] = rows;
        blocks.push(
          <div key={blockKey++} className="my-2 overflow-x-auto rounded-lg border border-slate-200">
            <table className="w-full text-left text-xs border-collapse">
              <thead className="bg-emerald-50 text-[#0F5132]">
                <tr>
                  {header.map((cell, idx) => (
                    <th key={idx} className="px-2.5 py-1.5 font-semibold border-b border-emerald-200">
                      {renderInline(cell)}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {bodyRows.map((row, rIdx) => (
                  <tr key={rIdx} className="bg-white">
                    {row.map((cell, cIdx) => (
                      <td key={cIdx} className="px-2.5 py-1.5 text-slate-700">
                        {renderInline(cell)}
                      </td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        );
      }
      continue;
    }

    // Unordered list (*, -, •)
    if (/^(\*|-|•)\s+/.test(trimmed)) {
      const items: string[] = [];
      while (i < lines.length && /^(\*|-|•)\s+/.test(lines[i].trim())) {
        items.push(lines[i].trim().replace(/^(\*|-|•)\s+/, ""));
        i++;
      }
      blocks.push(
        <ul key={blockKey++} className="my-1.5 space-y-1.5 pl-4 list-disc marker:text-emerald-600">
          {items.map((item, idx) => (
            <li key={idx} className="text-xs sm:text-sm text-slate-700 leading-relaxed">
              {renderInline(item)}
            </li>
          ))}
        </ul>
      );
      continue;
    }

    // Ordered list (1. 2. 3.)
    if (/^\d+\.\s+/.test(trimmed)) {
      const items: string[] = [];
      while (i < lines.length && /^\d+\.\s+/.test(lines[i].trim())) {
        items.push(lines[i].trim().replace(/^\d+\.\s+/, ""));
        i++;
      }
      blocks.push(
        <ol key={blockKey++} className="my-1.5 space-y-1.5 pl-4 list-decimal marker:font-semibold marker:text-[#0F5132]">
          {items.map((item, idx) => (
            <li key={idx} className="text-xs sm:text-sm text-slate-700 leading-relaxed">
              {renderInline(item)}
            </li>
          ))}
        </ol>
      );
      continue;
    }

    // Normal paragraph
    const paraLines: string[] = [];
    while (
      i < lines.length &&
      lines[i].trim() &&
      !/^(#{1,4})\s+/.test(lines[i].trim()) &&
      !/^(\*|-|•)\s+/.test(lines[i].trim()) &&
      !/^\d+\.\s+/.test(lines[i].trim()) &&
      !/^(-{3,}|\*{3,})$/.test(lines[i].trim()) &&
      !lines[i].trim().startsWith("|")
    ) {
      paraLines.push(lines[i].trim());
      i++;
    }
    blocks.push(
      <p key={blockKey++} className="text-xs sm:text-sm text-slate-800 leading-relaxed my-1.5">
        {renderInline(paraLines.join(" "))}
      </p>
    );
  }

  return <div className="space-y-0.5">{blocks}</div>;
}
