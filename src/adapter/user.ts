import { one } from "@nirvanacp/moksha/page";
import { clean, linkify, richText } from "./read.ts";
import type { OwnSettings, TextPart, UserData } from "../model.ts";

/** The About text in the account's own edit form, as HN stores it. */
const ownText = (draft: Element): TextPart[] => {
  const text = (draft.textContent ?? "").trim().slice(0, 6_000);
  return text ? [{ text }] : [];
};

/** The labels HN puts before the fields of the account's own profile, and the most text each one takes here. */
export const OWN_FIELDS = { about: 6_000, email: 254, showdead: 3, noprocrast: 3, maxvisit: 5, minaway: 5, delay: 2 } as const;
export type OwnField = keyof typeof OWN_FIELDS;
type Control = HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement;

/** The cells of the profile table by their label, without the colon. */
function cellsOf(box: Element) {
  const cells = new Map<string, Element>();
  for (const row of box.querySelectorAll("tr")) {
    const [label, value] = row.querySelectorAll(":scope > td");
    const name = clean(label?.textContent, 20).replace(/:$/, "").toLowerCase();
    if (name && value && !cells.has(name)) cells.set(name, value);
  }
  return cells;
}

/** The fields of the account's own profile form. Null on anybody else's profile. */
export function ownControls(box: Element) {
  const cells = cellsOf(box);
  const about = cells.get("about")?.querySelector("textarea");
  const form = about?.closest("form");
  if (!about || !form) return null;
  const controls = new Map<OwnField, Control>();
  for (const field of Object.keys(OWN_FIELDS) as OwnField[]) {
    const found = cells.get(field)?.querySelectorAll<Control>("textarea, select, input:not([type=hidden]):not([type=submit])");
    if (found?.length === 1 && found[0].closest("form") === form && found[0].getAttribute("name")) controls.set(field, found[0]);
  }
  return { form, controls };
}

/** What HN has stored in one field, whatever has been typed over it since. */
export function storedValue(control: Control): string {
  if (control.tagName === "SELECT") {
    const options = [...(control as HTMLSelectElement).querySelectorAll("option")];
    const chosen = options.find(option => option.hasAttribute("selected")) ?? options[0];
    return (chosen?.getAttribute("value") ?? chosen?.textContent ?? "").trim();
  }
  return (control.tagName === "TEXTAREA" ? control.textContent ?? "" : control.getAttribute("value") ?? "").trim();
}

function ownSettings(box: Element): OwnSettings | null {
  const own = ownControls(box);
  if (!own) return null;
  const values: OwnSettings = {};
  for (const [field, control] of own.controls) values[field] = storedValue(control).slice(0, OWN_FIELDS[field]);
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

export const profile = one({ root: "#bigbox", read: profileOf });
