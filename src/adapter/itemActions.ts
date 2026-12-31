import type { CommandSteps } from "@nirvanacp/moksha/page";
import { ORIGIN, validItemId, validUserName } from "../model.ts";

const commands = {
  favorite: ["favorite", "/fave"],
  unfavorite: ["unfavorite", "/fave"],
  downvote: ["", "/vote"],
  undown: ["undown", "/vote"],
  vouch: ["vouch", "/vouch"],
  unvouch: ["unvouch", "/vouch"],
  flagComment: ["flag", "/flag"],
  unflagComment: ["unflag", "/flag"],
  edit: ["edit", "/edit"],
  delete: ["delete", "/delete"],
} as const;
type Operation = keyof typeof commands;

function offered(row: Element, op: Operation) {
  const story = row.matches(".submission");
  const scope = story ? row.nextElementSibling?.querySelector(".subtext") : row.querySelector(".comhead");
  if (!scope || !validItemId(row.id)) return null;
  const [label, path] = commands[op];
  const candidates = op === "downvote" ? row.querySelectorAll('td.votelinks a[href]') : scope.querySelectorAll('a[href]');
  const controls = [...candidates].filter(link => {
    if (link.closest(".nosee,[hidden],.commtext") || (label && link.textContent?.trim().replace("-", "") !== label)) return false;
    try {
      const url = new URL(link.getAttribute("href")!, row.ownerDocument.location.href);
      const args = url.searchParams;
      if (url.origin !== ORIGIN || url.username || url.password || args.getAll("id").length !== 1 ||
          args.get("id") !== row.id || url.pathname !== path) return false;
      if (op === "edit" || op === "delete") return true;
      if (args.getAll("auth").length !== 1 || !args.get("auth")) return false;
      if (op === "unfavorite" || op === "unvouch" || op === "unflagComment") return args.getAll("un").length === 1 && args.get("un") === "t";
      if (args.has("un")) return false;
      if (op === "downvote") return link.id === "down_" + row.id && args.getAll("how").length === 1 && args.get("how") === "down";
      if (op === "undown") return link.id === "un_" + row.id && args.getAll("how").length === 1 && args.get("how") === "un";
      return true;
    } catch { return false; }
  });
  return controls.length === 1 ? controls[0] : null;
}

export function itemControls(row: Element) {
  const comment = !row.matches(".submission");
  return {
    ...(offered(row, "favorite") && { canFavorite: true }),
    ...(offered(row, "unfavorite") && { canUnfavorite: true }),
    ...(offered(row, "edit") && { canEdit: true }),
    ...(offered(row, "delete") && { canDelete: true }),
    ...(comment && offered(row, "downvote") && { canDownvote: true }),
    ...(comment && offered(row, "flagComment") && { canFlagComment: true }),
    ...(comment && offered(row, "vouch") && { canVouch: true }),
    ...(comment && offered(row, "undown") && { downvoted: true }),
    ...(comment && offered(row, "unflagComment") && { flagged: true }),
    ...(comment && offered(row, "unvouch") && { vouched: true }),
  };
}

const inverses = { favorite: "unfavorite", downvote: "undown", flagComment: "unflagComment", vouch: "unvouch" } as const;
export type Mark = keyof typeof inverses;

/** Turns one of HN's own marks on or off with the signed control beside this exact item. */
export function mark(doc: Document, args: unknown, forward: Mark): CommandSteps | { available: boolean; inverse: boolean } {
  const { id, account, undo, dryRun, receipt } = (args ?? {}) as Record<string, unknown>;
  if (!validItemId(id) || !validUserName(account) || typeof undo !== "boolean") throw Error("Invalid " + forward);
  const selector = 'tr.athing[id="' + id + '"]';
  const current = () => {
    const owners = doc.querySelectorAll("#me");
    const rows = doc.querySelectorAll(selector);
    if (doc.location.origin !== ORIGIN || owners.length !== 1 || owners[0].textContent?.trim() !== account ||
        rows.length !== 1 || !rows[0].closest("#hnmain") ||
        (forward !== "favorite" && rows[0].matches(".submission"))) return null;
    return rows[0];
  };
  const row = current();
  if (!row && dryRun === true) return { available: false, inverse: false };
  if (!row) throw Error("Item or account changed");
  const action = undo ? inverses[forward] : forward;
  const opposite = undo ? forward : inverses[forward];
  const link = offered(row, action);
  const inverse = offered(row, opposite);
  if (dryRun === true) return { available: !!link, inverse: !!inverse };
  if (!link || inverse || typeof receipt !== "string" || !receipt) throw Error("Check " + forward + " on Hacker News");
  const css = selector + (action === "downvote" ? " td.votelinks a[href]"
    : row.matches(".submission") ? " + tr .subtext a[href]" : " .comhead a[href]");
  const nth = [...doc.querySelectorAll(css)].indexOf(link);
  if (nth < 0) throw Error("The control changed");
  const href = link.getAttribute("href");
  return {
    steps: [{ op: "click", target: { css, nth } }],
    guard: target => target === link && link.isConnected && current() === row && offered(row, action) === link &&
      link.getAttribute("href") === href && !offered(row, opposite),
    until: () => current() !== row || offered(row, action) !== link,
    deadlineMs: 4500,
  };
}
