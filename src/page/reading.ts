import { FEED_RECORD_BYTES_MAX, type FeedLoad, type PageRecordInput } from "@nirvanacp/moksha/page";
import { sections } from "../adapter/info.ts";
import { richText } from "../adapter/read.ts";
import { ORIGIN, type TextPart, validItemId } from "../model.ts";
import { fixedTexts, isPlain } from "./fixed.ts";
import { siteNotice } from "./hn.ts";

/** Public reads never navigate the document that holds the account or a form. */
async function readPage(path: string, signal: AbortSignal) {
  const response = await fetch(new URL(path, ORIGIN), {
    mode: "same-origin", credentials: "omit", redirect: "error", signal,
  });
  if (!response.ok || !response.body) throw Error("Page unavailable");
  const stream = response.body.getReader();
  const decoder = new TextDecoder();
  let size = 0;
  let html = "";
  for (;;) {
    const { done, value } = await stream.read();
    if (done) break;
    size += value.byteLength;
    if (size > 2_000_000 || signal.aborted) {
      await stream.cancel();
      throw Error("Page too large");
    }
    html += decoder.decode(value, { stream: true });
  }
  const doc = new DOMParser().parseFromString(html + decoder.decode(), "text/html");
  if (!doc.body || siteNotice(doc)) throw Error("Page unavailable");
  return doc;
}

/** Preserve formatting across the per-record limit. A partial text must never look complete. */
function textRows(parts: TextPart[]): PageRecordInput[] {
  const encoder = new TextEncoder();
  const chunks: TextPart[][] = [[]];
  let bytes = 0, total = 0, length = 0;
  for (const part of parts) {
    length += part.text.length;
    const pieces = part.text.length > 6000 ? part.text.match(/[\s\S]{1,6000}/gu)! : [part.text];
    for (const text of pieces) {
      const piece = { ...part, text };
      const size = encoder.encode(JSON.stringify(piece)).byteLength + 1;
      total += size;
      if (size > FEED_RECORD_BYTES_MAX - 1000 || total > 170_000) throw Error("Text too long");
      if (bytes + size > FEED_RECORD_BYTES_MAX - 1000) {
        chunks.push([]);
        bytes = 0;
      }
      chunks[chunks.length - 1].push(piece);
      bytes += size;
    }
  }
  if (!length || length >= 60_000) throw Error("Text unavailable");
  return chunks.map((parts, index) => ({
    key: String(index), value: { parts, index, count: chunks.length },
  }));
}

/** Only the fixed guide names and positive comment IDs can select a public document. */
export const loadReading: FeedLoad = async (key, signal, feed) => {
  const [kind, name] = JSON.parse(key);
  if (location.origin !== ORIGIN || typeof name !== "string") throw Error("Open Hacker News first");
  let rows: PageRecordInput[];
  if (kind === "guide" && fixedTexts.includes(name)) {
    const page = await readPage(name, signal);
    if (!isPlain(page)) throw Error("The page is interactive");
    const guide = sections.read(page.documentElement);
    if (!guide) throw Error("Page unavailable");
    rows = textRows(guide.parts);
  } else if (kind === "comment" && validItemId(name)) {
    const page = await readPage("/item?id=" + name, signal);
    const parent = page.querySelector("table.fatitem tr.athing");
    const text = parent?.querySelector(".comment .commtext");
    if (parent?.id !== name || !text) throw Error("Comment unavailable");
    rows = textRows(richText(text, 60_000));
  } else throw Error("Unknown page");
  if (!signal.aborted) feed.publish(rows, { complete: true });
};
