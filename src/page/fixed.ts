import { ORIGIN } from "../model.ts";

/** The texts Hacker News keeps as plain files. They have no top bar, no form and no viewport tag. */
export const fixedTexts = ["/newsguidelines.html", "/newsfaq.html", "/formatdoc", "/newswelcome.html", "/showhn.html", "/security.html", "/bookmarklet.html"];

export const isFixedText = (doc: Document) => doc.location.origin === ORIGIN && fixedTexts.includes(doc.location.pathname);

/** Whether words can stand on this page in a place that its fields don't show: a frame, an editor or an element of its own. */
export const hidesWords = (doc: Document) => doc.designMode === "on" ||
  !!doc.querySelector("iframe, frame, frameset, object, embed, [contenteditable]:not([contenteditable='false' i])") ||
  [...doc.querySelectorAll("*")].some(node => node.localName.includes("-") || node.shadowRoot);

/** Whether a page is only text, with nothing on it that takes words. */
export const isPlain = (doc: Document) => !hidesWords(doc) && !doc.querySelector("form, input, textarea, select");

/** Without a viewport tag these pages are wider than the phone and run off its right edge. */
export function fitScreen(doc: Document) {
  if (!isFixedText(doc) || !isPlain(doc) || !doc.head || doc.querySelector("meta[name=viewport i]")) return;
  const meta = doc.createElement("meta");
  meta.name = "viewport";
  meta.content = "width=device-width, initial-scale=1";
  const style = doc.createElement("style");
  // A table with a width in pixels would still be too wide.
  style.textContent = "table, td, pre, img { max-width: calc(100vw - 16px) !important } pre { white-space: pre-wrap } body { overflow-wrap: anywhere }";
  doc.head.append(meta, style);
}
