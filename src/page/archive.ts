import type { FeedLoad, PageRecordInput } from "@nirvanacp/moksha/page";
import { SEARCH_ORIGIN, SEARCH_TYPES, validItemId, validUserName } from "../model.ts";
import { hitOf } from "./search.ts";

const periods: Record<string, number> = { last24h: 1, pastWeek: 7, pastMonth: 30, pastYear: 365 };
const qualifier = /^(?:(?:author|by):([\w-]+)|story:(\d+)|site:([\w.-]+)|(points|comments|date)>(\d+))$/i;

/** Translate the applet's search into one public, same-origin archive request. */
export function archiveRequest(key: string, now = Math.floor(Date.now() / 1000)) {
  if (!key.startsWith("archive:") || key.length > 1600) throw Error("Invalid archive request");
  const [q, type, sort, period, start, end, page, size, body, author, typo] = JSON.parse(key.slice(8));
  if (typeof q !== "string" || q.length > 200 || typeof type !== "string" || !Object.hasOwn(SEARCH_TYPES, type) ||
      !["byDate", "byPopularity"].includes(sort) || !Number.isInteger(page) || page < 0 || page > 10000 ||
      ![10, 20, 30, 50].includes(size) || [body, author, typo].some(v => typeof v !== "boolean")) throw Error("Invalid archive filters");
  const url = new URL(sort === "byDate" ? "/api/v1/search_by_date" : "/api/v1/search", SEARCH_ORIGIN);
  const tags = type === "all" ? [] : [type === "launch_hn" ? "story" : type];
  const words: string[] = type === "launch_hn" ? ["Launch HN:"] : [];
  const limits: string[] = [];
  let domain = "";
  for (const token of q.trim().split(/\s+/)) {
    const op = token.match(qualifier);
    if (!op) words.push(token);
    else if (validUserName(op[1])) tags.push("author_" + op[1]);
    else if (validItemId(op[2])) tags.push("story_" + op[2]);
    else if (op[3] && /^[a-z0-9.-]+$/i.test(op[3])) {
      domain = op[3].toLowerCase().replace(/^www\./, "");
      words.push(domain);
    } else if (op[4] && op[5]!.length <= (op[4].toLowerCase() === "date" ? 12 : 9)) {
      limits.push({ points: "points>", comments: "num_comments>", date: "created_at_i>" }[op[4].toLowerCase()]! + op[5]);
    } else throw Error("Check your search syntax");
  }
  if (period === "custom") {
    if (!Number.isSafeInteger(start) || !Number.isSafeInteger(end) || start < 0 || start >= end || end > 253402300799) throw Error("Invalid dates");
    limits.push("created_at_i>=" + start, "created_at_i<" + end);
  } else if (typeof period === "string" && Object.hasOwn(periods, period)) {
    limits.push("created_at_i>=" + (now - periods[period]! * 86400));
  } else if (period !== "all") throw Error("Invalid period");
  const attrs = ["title", "url"];
  if (body) attrs.push("story_text", "comment_text");
  if (author) attrs.push("author");
  const params = url.searchParams;
  params.set("query", words.join(" ").trim());
  if (tags.length) params.set("tags", tags.join(","));
  if (limits.length) params.set("numericFilters", limits.join(","));
  params.set("page", String(page));
  params.set("hitsPerPage", String(size));
  params.set("typoTolerance", String(typo));
  if (!body || !author) params.set("restrictSearchableAttributes", attrs.join(","));
  return { url, domain, page, size };
}

// One keyed publication keeps counts, hits and the page cursor from the same response.
export const loadArchive: FeedLoad = async (key, signal, feed) => {
  if (!key.startsWith("archive:")) return;
  if (location.origin !== SEARCH_ORIGIN) throw Error("Open the search page first");
  const { url, domain, page, size } = archiveRequest(key);
  const response = await fetch(url, { signal, credentials: "omit", redirect: "error" });
  if (!response.ok) throw Error("Archive unavailable");
  const result = await response.json();
  if (signal.aborted) return;
  if (!Array.isArray(result?.hits) || result.page !== page || !Number.isSafeInteger(result.nbPages) ||
      !Number.isSafeInteger(result.nbHits) || result.hits.length > size) throw Error("Unexpected archive response");
  const rows: PageRecordInput[] = [];
  const seen = new Set<string>();
  for (const raw of result.hits) {
    if (!raw || typeof raw !== "object") continue;
    if (domain) {
      try {
        const host = new URL(raw.url ?? raw.story_url).hostname.toLowerCase();
        // A whole address matches itself and what is under it. A bare name matches any site called that.
        if (domain.includes(".") ? host !== domain && !host.endsWith("." + domain)
          : !host.split(".").slice(0, -1).some(part => part.includes(domain))) continue;
      } catch { continue; }
    }
    const hit = hitOf(raw, document);
    if (!hit) continue;
    const id = hit.kind === "story" ? hit.story.id : hit.comment.id;
    if (seen.has(id)) continue;
    seen.add(id);
    if (hit.kind === "comment" && JSON.stringify(hit).length > 1400) {
      hit.comment.parts = [{ text: hit.comment.parts.map(p => p.text).join("").slice(0, 800) }];
      hit.comment.tooLong = true;
    }
    if (hit.kind === "story" && Array.isArray(raw._tags) && raw._tags.includes("job")) hit.story.job = true;
    rows.push({ key: id, value: hit });
  }
  rows.unshift({ key: "meta", value: { meta: { pages: result.nbPages, hits: result.nbHits, site: domain } } });
  feed.publish(rows, { complete: true });
};
