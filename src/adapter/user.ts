import { one } from "@nirvanacp/moksha/page";
import { clean, linkify, richText } from "./read.ts";
import { ORIGIN, type OwnSettings, type TextPart, type UserData } from "../model.ts";

/** The About text in the account's own edit form, as HN stores it. */
const ownText = (draft: Element): TextPart[] => {
  const text = (draft.textContent ?? "").trim().slice(0, 6_000);
  return text ? [{ text }] : [];
};

/** The labels HN puts before the fields of the account's own profile, and the most text each one takes here. */
const OWN_FIELDS = { about: 6_000, email: 254, showdead: 3, noprocrast: 3, maxvisit: 5, minaway: 5, delay: 2 } as const;
type OwnField = keyof typeof OWN_FIELDS;
type Control = HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement;

/** The cells of the profile table by their label, without the colon. A label that is there twice names neither cell. */
function cellsOf(box: Element) {
  const cells = new Map<string, Element>();
  const seen = new Set<string>();
  for (const row of box.querySelectorAll("tr")) {
    const [label, value] = row.querySelectorAll(":scope > td");
    const name = clean(label?.textContent, 20).replace(/:$/, "").toLowerCase();
    if (!name || !value) continue;
    if (seen.has(name)) cells.delete(name);
    else cells.set(name, value);
    seen.add(name);
  }
  return cells;
}

/** Whether a value is one HN keeps in this field. */
const allowedValue = (field: OwnField, value: string) => value.length <= OWN_FIELDS[field] &&
  (field === "showdead" || field === "noprocrast" ? value === "yes" || value === "no"
    : field === "maxvisit" || field === "minaway" || field === "delay" ? /^\d+$/.test(value) : true);

/**
 * The fields of the account's own profile form. Null on anybody else's profile, and when the form is not the one
 * known here. A field is left out when its control, its name or its value could mean more than one thing.
 */
function ownControls(box: Element) {
  const cells = cellsOf(box);
  const about = cells.get("about")?.querySelector("textarea");
  const form = about?.closest("form");
  const action = form?.getAttribute("action");
  if (!about || !form || !action || box.querySelectorAll("form").length !== 1) return null;
  if (new URL(action, ORIGIN).href !== ORIGIN + "/xuser" || form.getAttribute("method")?.toLowerCase() !== "post") return null;
  const names = [...form.querySelectorAll("textarea, select, input, button")].map(control => control.getAttribute("name"));
  const controls = new Map<OwnField, Control>();
  for (const field of Object.keys(OWN_FIELDS) as OwnField[]) {
    const found = cells.get(field)?.querySelectorAll<Control>("textarea, select, input:not([type=hidden]):not([type=submit])");
    if (found?.length !== 1 || found[0].closest("form") !== form || found[0].hasAttribute("disabled")) continue;
    const name = found[0].getAttribute("name");
    const value = storedValue(found[0]);
    if (name && names.filter(other => other === name).length === 1 && value !== null && allowedValue(field, value)) controls.set(field, found[0]);
  }
  return controls;
}

/** What HN has stored in one field, whatever has been typed over it since. Null when a list does not mark one choice. */
function storedValue(control: Control): string | null {
  if (control.tagName === "SELECT") {
    const chosen = control.querySelectorAll("option[selected]");
    return chosen.length === 1 ? (chosen[0].getAttribute("value") ?? chosen[0].textContent ?? "").trim() : null;
  }
  return (control.tagName === "TEXTAREA" ? control.textContent ?? "" : control.getAttribute("value") ?? "").trim();
}

function ownSettings(box: Element): OwnSettings | null {
  const own = ownControls(box);
  if (!own) return null;
  const values: OwnSettings = {};
  for (const [field, control] of own) values[field] = storedValue(control)!;
  return values;
}

/** A profile (`/user?id=`): a two-column table of labels such as "user:", "karma:" and "about:". */
function profileOf(box: Element): UserData | null {
  const cells = cellsOf(box);
  const name = clean(cells.get("user")?.textContent, 64);
  if (!name) return null;
  // On the signed-in account's own page the About cell is an edit form: a text box and a "help" link.
  const about = cells.get("about") ?? null;
  const draft = about?.querySelector("textarea");
  const own = ownSettings(box);
  return {
    name,
    created: clean(cells.get("created")?.textContent, 40) || null,
    karma: clean(cells.get("karma")?.textContent, 20) || null,
    about: linkify(draft ? ownText(draft) : richText(about, 6_000)),
    ...(own && { own }),
  };
}

/** The karma on the profile of [name]. Only the cells with these two labels are read, so nothing of the account's own form. */
export function karmaOf(page: Document, name: string): string | null {
  const rows = [...page.querySelectorAll("#bigbox tr")].map(row => row.querySelectorAll(":scope > td"));
  const only = (label: string) => {
    const found = rows.filter(cells => cells.length === 2 && clean(cells[0].textContent, 20).toLowerCase() === label);
    return found.length === 1 ? clean(found[0][1].textContent, 64) : null;
  };
  const karma = only("karma:");
  return only("user:") === name && karma !== null && /^\d{1,9}$/.test(karma) ? karma : null;
}

export const profile = one({ root: "#bigbox", read: profileOf });
