import type { FeedLoad, PageRecordInput } from "@nirvanacp/moksha/page";
import { account, comment, story } from "../adapter/read.ts";
import { FORM } from "../adapter/submit.ts";
import { ORIGIN, validItemId, validUserName } from "../model.ts";
import { mayBe } from "./people.ts";

export function libraryPath(path: string, owner: string, list: string): URL {
  if (!validUserName(owner) || !["favorites", "upvoted", "threads", "submitted"].includes(list)) throw Error("Invalid list");
  const url = new URL(path, ORIGIN);
  if (url.origin !== ORIGIN || url.pathname !== "/" + list || url.username || url.password || url.hash ||
      url.searchParams.get("id") !== owner || url.searchParams.getAll("id").length !== 1 ||
      [...url.searchParams].some(([field, value]) => field !== "id" &&
        (!["p", "next", "n"].includes(field) || !/^\d{1,20}$/.test(value)))) throw Error("Invalid list page");
  return url;
}

// Extract only data needed by the local library or activity check. Never export action links.
export function libraryRows(doc: Document, owner: string, list: string): PageRecordInput[] {
  if (account(doc) !== owner || doc.querySelectorAll("#me").length !== 1 || !doc.querySelector("#hnmain #me"))
    throw Error("Check the current account");
  const rows: PageRecordInput[] = [];
  // Item numbers only grow, so whatever is posted later has a higher one than every row here, readable or not.
  let newest = 0n;
  const seen = new Set<string>();
  const found = doc.querySelectorAll("#hnmain tr.athing");
  // A row without its own number could be anything, also the newest one.
  let numbered = found.length > 0;
  for (const row of found) {
    if (!validItemId(row.id) || seen.has(row.id)) { numbered = false; continue; }
    seen.add(row.id);
    if (BigInt(row.id) > newest) newest = BigInt(row.id);
    if (list === "threads") {
      const reply = comment(row);
      if (reply) rows.push({ key: reply.id, value: {
        id: reply.id, parent: reply.parent, author: reply.author, publishedAt: reply.publishedAt, depth: reply.depth,
        storyId: reply.onStory?.id, title: reply.onStory?.title, excerpt: reply.parts.map(p => p.text).join("").slice(0, 240),
      } });
    } else {
      const item = story(row);
      if (!item) continue;
      const { id, title, submitter, score, articleUrl, publishedAt, comments } = item;
      rows.push({ key: id, value: { id, title, submitter, score, articleUrl, publishedAt, comments } });
    }
  }
  const more = doc.querySelector("a.morelink")?.getAttribute("href");
  const next = more ? libraryPath(more, owner, list) : null;
  if (rows.length > 100 || (rows.length === 0 && seen.size)) throw Error("Check this list on Hacker News");
  rows.unshift({ key: "page", value: { next: next ? next.pathname + next.search : "", expected: rows.length, newest: numbered ? String(newest) : "", whole: numbered && rows.length === found.length } });
  return rows;
}

export const loadLibrary: FeedLoad = async (key, signal, feed) => {
  const [owner, list, path, visit] = JSON.parse(key);
  if (typeof path !== "string" || path.length > 300 || typeof visit !== "string" ||
      location.origin !== ORIGIN || !validUserName(owner) || !mayBe(owner)) throw Error("Reopen Hacker News");
  if (list === "submit") {
    // Whether the site's form says whose it is, read beside the page that is open.
    const answer = await fetch(new URL("/submit", ORIGIN), { signal, mode: "same-origin", redirect: "error", cache: "no-store" });
    const page = new DOMParser().parseFromString(answer.ok ? await answer.text() : "", "text/html");
    if (signal.aborted) return;
    const viewer = account(page);
    if (!page.querySelector(FORM) || viewer !== null && viewer !== owner) throw Error("Form unavailable");
    feed.publish([{ key: "page", value: { next: "", expected: 0, newest: "0", whole: true, named: viewer !== null } }], { complete: true });
    return;
  }
  const url = libraryPath(path, owner, list);
  const response = await fetch(url, { signal, mode: "same-origin", redirect: "error", cache: "no-store" });
  if (!response.ok) throw Error("List unavailable");
  const text = await response.text();
  if (signal.aborted || !mayBe(owner)) return;
  const page = new DOMParser().parseFromString(text, "text/html");
  feed.publish(libraryRows(page, owner, list), { complete: true });
};
