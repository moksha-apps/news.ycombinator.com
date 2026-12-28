import type { FeedLoad, PageRecordInput } from "@nirvanacp/moksha/page";
import { account, comment, story } from "../adapter/read.ts";
import { ORIGIN, validUserName } from "../model.ts";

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
  const seen = new Set<string>();
  for (const row of doc.querySelectorAll("#hnmain tr.athing")) {
    if (!row.id || seen.has(row.id)) continue;
    seen.add(row.id);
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
  rows.unshift({ key: "page", value: { next: next ? next.pathname + next.search : "", expected: rows.length } });
  return rows;
}

export const loadLibrary: FeedLoad = async (key, signal, feed) => {
  const [owner, list, path, visit] = JSON.parse(key);
  if (typeof path !== "string" || path.length > 300 || typeof visit !== "string" ||
      location.origin !== ORIGIN || account(document) !== owner) throw Error("Reopen Hacker News");
  const url = libraryPath(path, owner, list);
  const response = await fetch(url, { signal, mode: "same-origin", redirect: "error", cache: "no-store" });
  if (!response.ok) throw Error("List unavailable");
  const text = await response.text();
  if (signal.aborted || account(document) !== owner) return;
  const page = new DOMParser().parseFromString(text, "text/html");
  feed.publish(libraryRows(page, owner, list), { complete: true });
};
