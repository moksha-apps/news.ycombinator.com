import type { PageRecordInput, PageRuntime } from "@nirvanacp/moksha/page";
import { accountProfile } from "../adapter/account.ts";
import { feedComments, more, stories } from "../adapter/feed.ts";
import { sections } from "../adapter/info.ts";
import { head, THREAD_BYTES, threadParts } from "../adapter/item.ts";
import { account as mainAccount, entityPage, loginForm, moreLink, offersLogin } from "../adapter/read.ts";
import { FORM, form } from "../adapter/submit.ts";
import { profile } from "../adapter/user.ts";
import { FEEDS, THREAD_MAX, THREAD_PARTS, threadPartKey, type ItemValue, type PagingValue, type SessionValue } from "../shared/feeds.ts";

/** The records of rows that read; a row that does not read, or repeats a key, is left out. */
function records<T>(rows: Iterable<Element>, read: (row: Element) => T | null): PageRecordInput[] {
  const out: PageRecordInput[] = [];
  const seen = new Set<string>();
  for (const row of rows) {
    const value = read(row);
    if (value === null || !row.id || seen.has(row.id)) continue;
    seen.add(row.id);
    out.push({ key: row.id, value });
  }
  return out;
}

const moreOf = (doc: Document) => {
  const link = doc.querySelector("a.morelink");
  return link ? more.read(link) : null;
};

/**
 * What the top bar says about the account, or null on a page that says nothing: the submit pages
 * and the static guidelines and FAQ have no top bar. The same evidence as the `account` reader.
 */
function sessionOf(doc: Document): SessionValue | null {
  const guest = { guest: true, page: documentId(doc) } as const;
  if (loginForm(doc)) return guest;
  const path = doc.location.pathname;
  const main = doc.querySelector("#hnmain");
  if (!main || ((path === "/submit" || path === "/r") && !main.querySelector("#me"))) return null;
  const owner = accountProfile.read(main);
  if (owner) return { ...owner, page: documentId(doc) };
  return offersLogin(main) ? guest : null;
}

const documents = new WeakMap<Document, string>();

/** A name for this one document, so that the applet can tell its rows from those of the page before it. */
export function documentId(doc: Document): string {
  let id = documents.get(doc);
  if (!id) documents.set(doc, id = Date.now().toString(36) + Math.random().toString(36).slice(2, 8));
  return id;
}

const readings = new WeakMap<Document, { text: string; count: number }>();

/**
 * A name for one reading of an item page. The story and each part of its comments travel apart, and a page can be read
 * again after HN changes something in it, so they all say which reading they are from. A page that reads the same
 * keeps its name.
 */
function readingId(doc: Document, content: unknown): string {
  const text = JSON.stringify(content);
  const last = readings.get(doc);
  if (last?.text === text) return `${documentId(doc)}.${last.count}`;
  const count = (last?.count ?? 0) + 1;
  readings.set(doc, { text, count });
  return `${documentId(doc)}.${count}`;
}

/**
 * What a row says about where it was read: the document, and who its top bar named, which is empty for a guest.
 * A page that does not say who is reading leaves it out, and the applet shows such rows without votes or controls.
 */
function origin(session: SessionValue | null): { seenBy?: string } {
  if (session === null) return {};
  return { seenBy: `${session.page} ${"name" in session ? session.name : ""}` };
}

const stamped = (rows: PageRecordInput[], from: object): PageRecordInput[] =>
  rows.map(row => ({ ...row, value: { ...row.value as object, ...from } }));

// Only inspect standalone site notices. A story, comment or profile can quote this wording.
export function siteNotice(doc: Document) {
  if (!doc.body || doc.querySelector(".athing, .commtext, .toptext, .titleline, form, textarea, #about")) return null;
  const box = doc.querySelector("#bigbox") ?? doc.body;
  const text = (box.textContent ?? "").slice(0, 1200).replace(/\s+/g, " ").trim();
  if (/\bget back to work\b|\byou(?:'ve| have) been on (?:hacker news|here) (?:for )?too long\b/i.test(text)) {
    // A notice can also mention how many minutes the visit lasted. Only show a remaining wait.
    const match = /\b(?:(?:try again|come back|return|back) in|wait(?: another)?) (\d{1,5}) (minute|second)s?\b/i.exec(text)
      ?? /\b(\d{1,5}) (minute|second)s? (?:left|remaining)\b/i.exec(text);
    const seconds = match ? Number(match[1]) * (match[2]?.toLowerCase() === "minute" ? 60 : 1) : 0;
    return { kind: "break", until: seconds ? Date.now() + seconds * 1000 : 0 };
  }
  if (/\b(?:please slow down|too many requests|rate limit exceeded|you're submitting too fast)\b/i.test(text))
    return { kind: "rate" };
  if (/^(?:sorry, )?(?:this (?:story|item) (?:has been|is) )?flagged\b/i.test(text)) return { kind: "flagged" };
  return null;
}

/** Whether a form holds something other than what HN sent with it. */
function changed(form: Element): { changed?: true } {
  const edited = [...form.querySelectorAll<HTMLInputElement | HTMLTextAreaElement>("[name=title], [name=url], [name=text]")]
    .some(field => typeof field.defaultValue === "string" && field.value !== field.defaultValue);
  return edited ? { changed: true } : {};
}

/**
 * Reads an HN page once and publishes what it shows under `key`, using the adapter's read
 * functions. Each page fills the feeds of its kind: a list, an item, a profile, an information
 * page or the submit form. The session feed follows the top bar on every page that has one.
 */
export function publishHn(page: PageRuntime, doc: Document, key: string) {
  const path = doc.location.pathname;
  const session = sessionOf(doc);
  if (session !== null) page.feed(FEEDS.session).set(session);
  const from = origin(session);

  const notice = siteNotice(doc);
  if (notice) {
    page.feed("site_notice", key).set(notice);
    return;
  }

  // An item or profile publishes once HN's layout or its bare "No such" answer is there; a
  // missing one publishes nothing, so the screen can say so.
  if ((path === "/item" || path === "/user") && !entityPage(doc)) return;
  if (path === "/item") {
    const table = doc.querySelector("table.fatitem");
    const tree = doc.querySelector("table.comment-tree");
    // The thread in parts that each fit one publish, so the platform never trims a part; the
    // screen watches the first and opens the next ones as the person asks for more.
    // Every comment also says where it was read, which the split does not count.
    const bytes = THREAD_BYTES - THREAD_MAX * JSON.stringify({ ...from, reading: `${documentId(doc)}.99999` }).length;
    const thread = tree ? threadParts(tree, { max: THREAD_MAX, parts: THREAD_PARTS, bytes }) : { parts: [[]], total: 0, rest: null };
    // A comment that could not be read may be one of those that answer the story, so then nobody knows how many do.
    const every = tree?.querySelectorAll("tr.athing.comtr").length === thread.total;
    const value: ItemValue = {
      ...from,
      reading: "",
      head: table ? head.read(table) : null,
      parts: thread.parts.length,
      total: thread.total,
      tops: !every ? 0 : thread.parts.flat().filter(entry => entry.value.depth === 0).length,
      rest: thread.rest,
      more: moreOf(doc),
    };
    const reading = readingId(doc, [value, thread.parts]);
    value.reading = reading;
    page.feed(FEEDS.item, key).set(value);
    const complete = value.more === null && value.rest === null;
    thread.parts.forEach((part, index) =>
      page.feed(FEEDS.thread, threadPartKey(key, index)).publish(stamped(part, { ...from, reading }), { complete: complete && index === thread.parts.length - 1 }));
    return;
  }
  if (path === "/user") {
    const box = doc.querySelector("#bigbox");
    page.feed(FEEDS.profile, key).set(box ? { ...profile.read(box), ...from } : null);
    return;
  }
  if (path === "/submitlink") {
    // The form HN fills in from a link. Only whether the person changed it is said, never the words.
    const element = doc.querySelector(FORM);
    page.feed(FEEDS.form, "/submit").set(element ? { unidentified: true, ...changed(element) } : null);
    return;
  }
  if (path === "/submit" || path === "/r") {
    const element = doc.querySelector(FORM);
    const owner = mainAccount(doc);
    const result = element ? (owner ? { ...form.read(element), owner } : { unidentified: true, ...changed(element) }) : null;
    page.feed(FEEDS.form, key).set(result);
    // The original editor can remain mounted across navigation to the rejection
    // page. Never send a different account's field values to that editor.
    if (path === "/r" && element) page.feed(FEEDS.form, "/submit").set({ rejected: true, ...changed(element) });
    return;
  }
  if (["/formatdoc", "/newsfaq.html", "/newsguidelines.html", "/lists", "/leaders", "/topcolors"].includes(path)) {
    page.feed(FEEDS.info, key).set(sections.read(doc.documentElement));
    return;
  }
  const main = doc.querySelector("#hnmain");
  if (!main && !loginForm(doc)) return;
  const link = doc.querySelector("a.morelink");
  const paging: PagingValue = { ...from, more: link ? moreLink(link) : null };
  const complete = paging.more === null;
  // Private lists and parameterized routes never share the public startup feed.
  const front = ["/", "/newest", "/best", "/ask", "/show", "/jobs", "/front"].includes(key);
  const list = main ? records(main.querySelectorAll(stories.items), stories.read) : [];
  // Signed-in lists can omit hidden stories. Only a positive login link
  // identifies a public ordering safe for the next launch.
  if (front) {
    const publicView = session !== null && "guest" in session && !loginForm(doc);
    page.feed(FEEDS.front, key).publish(list.map(row => ({
      key: row.key, value: { ...row.value as object, ...from, publicView },
    })), { complete });
  } else page.feed(FEEDS.stories, key).publish(stamped(list, from), { complete });
  page.feed(FEEDS.comments, key).publish(
    stamped(main ? records(main.querySelectorAll(feedComments.items), feedComments.read) : [], from), { complete });
  page.feed(FEEDS.paging, key).set(paging);
}
