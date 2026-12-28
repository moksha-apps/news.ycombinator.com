import type { CommandSteps } from "@nirvanacp/moksha/page";
import { ORIGIN, validItemId, validUserName } from "../model.ts";

type Operation = "hide" | "flag";

/** Match only HN's own signed control, in the subtext belonging to this exact story. */
function controls(row: Element, operation: Operation) {
  const scope = row.nextElementSibling?.querySelector(".subtext");
  const absent = { forward: null, reverse: null };
  if (!scope) return absent;
  let match: HTMLAnchorElement | null = null;
  let undo = false;
  for (const link of scope.querySelectorAll<HTMLAnchorElement>("a[href]")) {
    const label = link.textContent?.trim().replace("-", "");
    if ((label !== operation && label !== "un" + operation) || link.closest(".nosee,[hidden]")) continue;
    let url: URL;
    try { url = new URL(link.getAttribute("href")!, row.ownerDocument.location.href); }
    catch { continue; }
    const params = url.searchParams;
    if (url.origin !== ORIGIN || url.username || url.password || params.getAll("id").length !== 1 ||
        params.get("id") !== row.id || params.getAll("auth").length !== 1 || !params.get("auth")) continue;
    const reverse = params.getAll("un");
    const direction = reverse.length === 0 ? url.pathname === "/" + label
      : label !== operation && reverse.length === 1 && reverse[0] === "t" && url.pathname === "/" + operation;
    if (!direction) continue;
    // A duplicate or opposing control during a page refresh proves neither state.
    if (match) return absent;
    match = link;
    undo = label !== operation;
  }
  return undo ? { forward: null, reverse: match } : { forward: match, reverse: null };
}

export function moderationControls(row: Element) {
  const hide = controls(row, "hide");
  return {
    ...(hide.forward && { canHide: true }),
    ...(hide.reverse && { canUnhide: true }),
    ...(controls(row, "flag").forward && { canFlag: true }),
  };
}

export function moderate(doc: Document, args: unknown, operation: Operation): CommandSteps | { available: boolean; inverse: boolean } {
  const { id, account, receipt, dryRun, undo } = (args ?? {}) as Record<string, unknown>;
  if (!validItemId(id) || !validUserName(account) || (undo !== false && !(undo === true && operation === "hide"))) {
    throw new Error("Invalid story action.");
  }
  const rowSelector = 'tr.athing.submission[id="' + id + '"]';
  const current = () => {
    const rows = doc.querySelectorAll(rowSelector);
    const accounts = doc.querySelectorAll("#me");
    if (doc.location.origin !== ORIGIN || accounts.length !== 1 || accounts[0].textContent?.trim() !== account ||
        rows.length !== 1 || !rows[0].closest("#hnmain")) return null;
    return rows[0];
  };
  const row = current();
  if (!row && dryRun === true) return { available: false, inverse: false };
  if (!row) throw new Error("Story or account changed.");
  const action = undo ? "reverse" : "forward";
  const pair = controls(row, operation);
  const link = pair[action];
  if (dryRun === true) return { available: !!link, inverse: !!pair[undo ? "forward" : "reverse"] };
  if (!link || typeof receipt !== "string" || !receipt) throw new Error("No verified control for this story.");
  const selector = rowSelector + " + tr .subtext a[href]";
  const index = [...doc.querySelectorAll(selector)].indexOf(link);
  if (index < 0) throw new Error("Story control changed.");
  const href = link.getAttribute("href");
  return {
    steps: [{ op: "click", target: { css: selector, nth: index } }],
    guard: target => target === link && link.isConnected && current() === row && controls(row, operation)[action] === link
      && link.getAttribute("href") === href,
    until: () => current() !== row || controls(row, operation)[action] !== link,
    deadlineMs: 4500,
  };
}
