import { ORIGIN, validItemId } from "../model.ts";
import { mark, type Mark } from "../adapter/itemActions.ts";
import { moderate, seenHide } from "../adapter/moderation.ts";
import { account } from "../adapter/read.ts";

/** Read the same offered action before a click and when the receipt is checked. */
export function voteControl(doc: Document, id: string) {
  if (!validItemId(id) || doc.location?.origin !== ORIGIN) return null;
  let offered = null;
  for (const direction of ["up", "un"] as const) {
    const links = doc.querySelectorAll<HTMLAnchorElement>(`a[id="${direction}_${id}"]`);
    if (links.length > 1) return null;
    const link = links[0];
    if (!link || link.closest(".nosee,[hidden]")) continue;
    if (offered || !link.closest("#hnmain")) return null;
    // It has to stand in the row it names, or in the line under that row. Elsewhere it is about something else.
    const row = link.closest("tr.athing") ?? link.closest("tr")?.previousElementSibling;
    if (row?.id !== id) return null;
    // The same link takes back a downvote. It says nothing about an upvote.
    if (direction === "un" && link.textContent?.trim() === "undown") return null;
    let url: URL;
    try { url = new URL(link.getAttribute("href") ?? "", doc.location.href); }
    catch { return null; }
    const p = url.searchParams;
    if (url.origin !== ORIGIN || url.username || url.password || url.pathname !== "/vote" ||
        p.getAll("id").length !== 1 || p.get("id") !== id || p.getAll("how").length !== 1 ||
        p.get("how") !== direction || p.getAll("auth").length !== 1 || !p.get("auth")) return null;
    offered = { link, direction };
  }
  return offered;
}

/** The same link also takes back a downvote. Only this exact label says that there is an upvote. */
export const takesBackUpvote = (link: Element) => link.textContent?.trim() === "unvote";

/**
 * What the applet accepts as an answer about a mark. For a vote the page has to show the label that the press
 * requires as well, in the same row. For Hide only the forms count that were seen on the site: the story's own page
 * answers either way, the Hidden list says that it is hidden, and the front page only that it is not hidden yet.
 */
export function shownEvidence(doc: Document, args: unknown) {
  const [operation, id] = String((args as { target?: unknown } | null)?.target ?? "").split(":");
  if (operation === "vote" || operation === "unvote") {
    const vote = voteControl(doc, id);
    if (!vote || vote.direction === "un" && !takesBackUpvote(vote.link)) return null;
  }
  if (operation === "hide" || operation === "unhide") {
    const seen = seenHide(doc, id);
    if (!seen || operation === "unhide" && seen.place === "front") return null;
  }
  return toggleEvidence(doc, args);
}

const marks: Record<string, [Mark, boolean]> = {
  favorite: ["favorite", false], unfavorite: ["favorite", true],
  downvote: ["downvote", false], undown: ["downvote", true],
  "flag-comment": ["flagComment", false], "unflag-comment": ["flagComment", true],
  vouch: ["vouch", false], unvouch: ["vouch", true],
};

// A revision is relative to the requested transition. Only the inverse website
// control proves the change. A disappearing row or ambiguous link proves nothing.
export function toggleEvidence(doc: Document, args: unknown) {
  const { target, submissionId, attemptId } = (args ?? {}) as Record<string, unknown>;
  if (typeof target !== "string" || doc.location.origin !== ORIGIN) return null;
  const [operation, id, extra] = target.split(":");
  const owner = account(doc);
  if (!owner || extra !== undefined || !validItemId(id)) return null;
  let changed: boolean;
  if (operation === "vote" || operation === "unvote") {
    const vote = voteControl(doc, id);
    if (!vote) return null;
    changed = operation === "vote" ? vote.direction === "un" : vote.direction === "up";
  } else if (Object.hasOwn(marks, operation)) {
    const [name, undo] = marks[operation];
    const state = mark(doc, { id, account: owner, dryRun: true, undo }, name);
    if (!("inverse" in state) || state.available === state.inverse) return null;
    changed = state.inverse;
  } else if (operation === "hide" || operation === "flag" || operation === "unhide") {
    const state = moderate(doc, { id, account: owner, dryRun: true, undo: operation === "unhide" },
      operation === "flag" ? "flag" : "hide");
    if (!("inverse" in state) || state.available === state.inverse) return null;
    changed = state.inverse;
  } else return null;
  return { target, submissionId, attemptId, revision: changed ? "1" : "0", accepted: changed };
}
