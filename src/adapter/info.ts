import { one } from "@nirvanacp/moksha/page";
import type { InfoData, TextPart } from "../model.ts";
import { account, clean, offersLogin, richText } from "./read.ts";

const BREAK = "\n\n";
const blank = (part: TextPart) => !part.href && part.text.trim() === "";

/**
 * HN lays these pages out with tables, spacer cells and hard-wrapped lines, which read as runs of
 * empty paragraphs and broken sentences. Keeps one break per run of breaks, joins wrapped lines
 * outside code, trims both ends, and drops a first heading that repeats the page title.
 */
function tidy(parts: TextPart[], title: string): TextPart[] {
  const kept: TextPart[] = [];
  const last = () => kept[kept.length - 1];
  for (const part of parts) {
    if (part.text === BREAK) {
      if (kept.length > 0 && last().text !== BREAK) kept.push(part);
    } else if (part.code) kept.push(part);
    else {
      let text = part.text.replace(/\s*\n\s*/g, " ");
      // A paragraph starts at its first word.
      if (kept.length === 0 || last().text === BREAK) text = text.trimStart();
      if (text) kept.push({ ...part, text });
    }
  }
  while (kept.length > 0 && blank(last())) kept.pop();
  if (kept[0]?.text.trim() === title) kept.shift();
  while (kept.length > 0 && blank(kept[0])) kept.shift();
  return kept;
}

/** The leaders table: a rank, a link to the person and their karma. */
function leadersOf(doc: Document): NonNullable<InfoData["leaders"]> {
  return [...doc.querySelectorAll("#bigbox tr.athing")].flatMap(row => {
    const name = clean(row.querySelector("a[href^='user?id=']")?.textContent, 64);
    const karma = clean(row.lastElementChild?.textContent, 16);
    return name ? [{ name, karma: /^\d+$/.test(karma) ? karma : null }] : [];
  });
}

/** The colours table: a code and a cell painted with it. */
function colorsOf(doc: Document): string[] {
  const codes = [...doc.querySelectorAll("#bigbox td[bgcolor]")].map(cell => clean(cell.getAttribute("bgcolor"), 7).toLowerCase());
  return [...new Set(codes.filter(code => /^#[0-9a-f]{6}$/.test(code)))];
}

/**
 * HN's information pages: guidelines, FAQ, formatting help, lists, leaders and colours. The guidelines
 * and FAQ are static files outside HN's layout table and without its top bar, so they do not
 * show the account; the others do.
 */
function sectionsOf(html: Element): InfoData {
  const doc = html.ownerDocument;
  const body = html.querySelector("#bigbox") ?? html.querySelector("body");
  const title = clean(doc.title.replace(/\s*\|\s*Hacker News$/, ""), 120) || "Hacker News";
  if (doc.location?.pathname === "/leaders") return { title, parts: [], leaders: leadersOf(doc) };
  if (doc.location?.pathname === "/topcolors") return { title, parts: [], colors: colorsOf(doc) };
  return { title, parts: tidy(richText(body, 60_000), title) };
}

export const sections = one({ root: "html", read: sectionsOf });

/** An information page is ready once its body is parsed; it may lack HN's layout table. */
export const infoReady = (doc: Document) => doc.readyState !== "loading" && doc.body !== null;

/** The guidelines and FAQ are static files without HN's top bar, so they say nothing about the account. */
export const infoAccount = (doc: Document) => (doc.querySelector("#hnmain") ? account(doc) ?? (offersLogin(doc) ? false : null) : null);
