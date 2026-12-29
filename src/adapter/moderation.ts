import type { CommandSteps } from "@nirvanacp/moksha/page";
import { ORIGIN, validItemId, validUserName } from "../model.ts";

type Operation = "hide" | "flag";

const CONCEALED = ".nosee,[hidden],[aria-hidden=true]";

/** Whether a person could see and press this link. The styles count as well as the markup. */
function visible(link: Element) {
  if (link.closest(CONCEALED)) return false;
  const view = link.ownerDocument.defaultView;
  for (let part: Element | null = link; part; part = part.parentElement) {
    const style = view?.getComputedStyle?.(part);
    if (style && (style.display === "none" || style.opacity === "0" || part === link && /^(?:hidden|collapse)$/.test(style.visibility))) return false;
  }
  return true;
}

/** What a link that has to do with [operation] does to the story [id], or null when it is not exactly HN's own control. */
function directionOf(link: HTMLAnchorElement, url: URL | null, label: string, operation: Operation, id: string) {
  if (!url || url.origin !== ORIGIN || url.username || url.password || link.closest(CONCEALED)) return null;
  const params = url.searchParams;
  const names = [...params.keys()];
  if (new Set(names).size !== names.length || names.some(name => !["id", "auth", "goto", "un"].includes(name)) ||
      params.get("id") !== id || !params.get("auth")) return null;
  const un = params.get("un");
  if (label === operation) return un === null && url.pathname === "/" + operation ? "forward" : null;
  if (label !== "un" + operation) return null;
  return un === null && url.pathname === "/un" + operation || un === "t" && url.pathname === "/" + operation ? "reverse" : null;
}

/**
 * Match only HN's own signed control, in the subtext belonging to this exact story. Everything there that is labelled
 * like it or leads to it has to be that one control. A second, hidden or malformed one means that nothing is offered.
 */
function controls(row: Element, operation: Operation) {
  const absent = { forward: null, reverse: null };
  const scope = row.nextElementSibling?.querySelector(".subtext");
  if (!scope) return absent;
  let match: HTMLAnchorElement | null = null;
  let direction: "forward" | "reverse" | null = null;
  for (const link of scope.querySelectorAll<HTMLAnchorElement>("a[href]")) {
    const label = (link.textContent ?? "").trim().replace("-", "");
    let url: URL | null = null;
    try { url = new URL(link.getAttribute("href")!, row.ownerDocument.location.href); } catch { /* It names no page. */ }
    if (label !== operation && label !== "un" + operation && url?.pathname !== "/" + operation && url?.pathname !== "/un" + operation) continue;
    // The plain link that a signed-out reader gets leads to the login page. It carries no signature and offers nothing.
    if (url && label === operation && url.origin === ORIGIN && url.pathname === "/" + operation &&
        url.searchParams.get("id") === row.id && !url.searchParams.has("auth") && !url.searchParams.has("un")) continue;
    direction = match ? null : directionOf(link, url, label, operation, row.id);
    if (!direction) return absent;
    match = link;
  }
  return direction === "reverse" ? { forward: null, reverse: match } : { forward: match, reverse: null };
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
  // Reading a list looks at the markup alone. Before a press, and as proof, the link also has to be on screen.
  const offered = (row: Element) => {
    const pair = controls(row, operation);
    const link = pair.forward ?? pair.reverse;
    return link && visible(link) ? pair : { forward: null, reverse: null };
  };
  const pair = offered(row);
  const link = pair[action];
  if (dryRun === true) return { available: !!link, inverse: !!pair[undo ? "forward" : "reverse"] };
  if (!link || typeof receipt !== "string" || !receipt) throw new Error("No verified control for this story.");
  const selector = rowSelector + " + tr .subtext a[href]";
  const index = [...doc.querySelectorAll(selector)].indexOf(link);
  if (index < 0) throw new Error("Story control changed.");
  const href = link.getAttribute("href");
  return {
    steps: [{ op: "click", target: { css: selector, nth: index } }],
    guard: target => target === link && link.isConnected && current() === row && offered(row)[action] === link
      && link.getAttribute("href") === href,
    // Only the opposite control shows that it worked. A row that went away says nothing.
    until: () => {
      const now = current();
      return !!now && !!offered(now)[undo ? "forward" : "reverse"];
    },
    deadlineMs: 4500,
  };
}
