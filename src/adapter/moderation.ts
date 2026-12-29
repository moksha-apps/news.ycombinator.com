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
  return un === "t" && url.pathname === "/" + operation ? "reverse" : null;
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

/** What a link about hiding is called, leads to or is marked as. One of these is enough to count it. */
function aboutHiding(link: Element, base: string) {
  if (/^un-?hide$|^hide$/i.test((link.textContent ?? "").trim()) || link.classList.contains("hider")) return true;
  try { return /^\/(?:un)?hide$/.test(new URL(link.getAttribute("href") ?? "", base).pathname); } catch { return false; }
}

/**
 * The one link about hiding the story [id], exactly as the site was seen to offer it on 2026-12-29, and what it says.
 * The front page has "hide" with the classes "clicky hider". A story's own page has "hide" or "un-hide" without a class,
 * and the Hidden list of the account on the page has "un-hide". Any other page, form, copy or second link gives null,
 * also the "un-hide" of the front page, which was never seen.
 */
export function seenHide(doc: Document, id: string): { link: HTMLAnchorElement; hidden: boolean; place: "front" | "item" | "list" } | null {
  const { origin, pathname, search, href: base } = doc.location;
  const names = doc.querySelectorAll("#me");
  const owner = names[0]?.textContent?.trim();
  if (!validItemId(id) || origin !== ORIGIN || doc.querySelector("base") || names.length !== 1 || !validUserName(owner) || !visible(names[0])) return null;
  const place = pathname === "/" && search === "" ? "front" : pathname === "/item" && search === "?id=" + id ? "item"
    : pathname === "/hidden" && search === "?id=" + owner ? "list" : null;
  const rows = doc.querySelectorAll('[id="' + id + '"]');
  const row = rows[0];
  if (!place || rows.length !== 1 || !row.matches("tr.athing.submission") || !row.closest("#hnmain")) return null;
  const below = row.nextElementSibling;
  if (!below || below.matches(".athing") || below.querySelectorAll(".subtext").length !== 1) return null;
  const links = [...row.querySelectorAll("a"), ...below.querySelectorAll("a")].filter(link => aboutHiding(link, base));
  const link = links[0] as HTMLAnchorElement | undefined;
  if (!link || links.length !== 1 || !link.closest(".subtext") || link.hasAttribute("onclick") || !visible(link)) return null;
  const label = link.textContent?.trim();
  const hidden = label === "un-hide";
  if (!hidden && label !== "hide" || (place === "front" ? hidden : place === "list" && !hidden)) return null;
  if ([...link.classList].sort().join(" ") !== (place === "front" ? "clicky hider" : "")) return null;
  let url: URL;
  try { url = new URL(link.getAttribute("href") ?? "", base); } catch { return null; }
  const params = url.searchParams;
  if (url.origin !== ORIGIN || url.pathname !== "/hide" || url.username || url.password || url.hash ||
      [...params.keys()].sort().join() !== (hidden ? "auth,goto,id,un" : "auth,goto,id") || params.get("id") !== id ||
      !params.get("auth") || !params.get("goto") || hidden && params.get("un") !== "t") return null;
  return { link, hidden, place };
}

/** Whether the middle of this link is on the screen with nothing over it, which is where a press lands. */
function uncovered(link: Element) {
  if (link.closest("[inert]")) return false;
  const box = link.getBoundingClientRect();
  if (box.width <= 0 || box.height <= 0) return false;
  const top = link.ownerDocument.elementFromPoint(box.left + box.width / 2, box.top + box.height / 2);
  return !!top && link.contains(top);
}

/** The link that hides the story [id] in place. Only the front page has one. */
export function hideInPlace(doc: Document, id: unknown) {
  const seen = typeof id === "string" ? seenHide(doc, id) : null;
  return seen?.place === "front" && !seen.hidden ? seen.link : null;
}

/** Hides one story. Everything is asked again right before the press, and nothing on the front page can confirm it. */
export function hideOnce(doc: Document, args: Record<string, unknown>, same: () => boolean): CommandSteps {
  const link = same() ? hideInPlace(doc, args.id) : null;
  if (!link || typeof args.receipt !== "string" || !args.receipt) throw new Error("No verified control for this story.");
  const href = link.getAttribute("href");
  const selector = 'tr.athing.submission[id="' + args.id + '"] + tr .subtext a.clicky.hider';
  return {
    steps: [{ op: "click", target: { css: selector } }],
    guard: target => target === link && link.isConnected && link.getAttribute("href") === href && same() &&
      hideInPlace(doc, args.id) === link && uncovered(link),
    until: () => seenHide(doc, String(args.id))?.hidden === true,
    deadlineMs: 4500,
  };
}

export function moderationControls(row: Element) {
  const hide = controls(row, "hide");
  return {
    ...(hide.forward && { canHide: true }),
    ...(hide.reverse && seenHide(row.ownerDocument, row.id)?.hidden && { canUnhide: true }),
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
