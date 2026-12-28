import { ORIGIN, validItemId } from "../model.ts";
import { favorite } from "../adapter/itemActions.ts";
import { moderate } from "../adapter/moderation.ts";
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
  } else if (operation === "favorite" || operation === "unfavorite") {
    const state = favorite(doc, { id, account: owner, dryRun: true, undo: operation === "unfavorite" });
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
