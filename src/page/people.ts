import type { CommandSteps, FeedLoad } from "@nirvanacp/moksha/page";
import { account, comment, entityPage } from "../adapter/read.ts";
import { head } from "../adapter/item.ts";
import { allowedValue, OWN_FIELDS, ownControls, profile, type OwnField } from "../adapter/user.ts";
import { ORIGIN, validItemId, validUserName } from "../model.ts";

async function pageOf(path: string, signal: AbortSignal) {
  const response = await fetch(new URL(path, ORIGIN), { signal, mode: "same-origin", redirect: "error", cache: "no-store" });
  if (!response.ok) throw Error("Page unavailable");
  return new DOMParser().parseFromString(await response.text(), "text/html");
}

/**
 * Reads about one person beside the page that is open: `["profile", name, visit]` is the
 * signed-in account's own profile, `["latest", name, visit]` anybody's newest comment and
 * `["item", id, visit]` one story with its text, read as the account that is signed in.
 */
export const loadPerson: FeedLoad = async (key, signal, feed) => {
  const [part, name] = JSON.parse(key);
  if (!(part === "item" ? validItemId(name) : validUserName(name)) || location.origin !== ORIGIN) throw Error("Reopen Hacker News");
  if (part === "profile") {
    if (account(document) !== name) throw Error("Check the current account");
    const page = await pageOf("/user?id=" + name, signal);
    const box = page.querySelector("#bigbox");
    const value = box && profile.read(box);
    if (signal.aborted) return;
    // The answer must still belong to the account that asked, on both sides.
    if (!value || value.name !== name || account(page) !== name || account(document) !== name) throw Error("Check the current account");
    feed.publish([{ key: name, value }], { complete: true });
  } else if (part === "item") {
    const owner = account(document);
    const page = await pageOf("/item?id=" + name, signal);
    const table = page.querySelector("table.fatitem");
    const item = table && head.read(table);
    if (signal.aborted) return;
    if (!owner || account(page) !== owner || account(document) !== owner || item?.story?.id !== name || !item) throw Error("Check the current account");
    feed.publish([{ key: name, value: { story: item.story, text: item.text } }], { complete: true });
  } else if (part === "latest") {
    const page = await pageOf("/threads?id=" + name, signal);
    if (signal.aborted) return;
    if (!page.querySelector("#hnmain")) throw Error("Page unavailable");
    const rows = [...page.querySelectorAll("#hnmain tr.athing")].map(row => comment(row));
    const latest = rows.find(row => row?.author === name);
    feed.publish(latest ? [{ key: latest.id, value: latest }] : [], { complete: true });
  } else throw Error("Unknown part");
};

/** Whether a control still holds what HN sent. */
function untyped(control: Element) {
  if (control.tagName === "SELECT") {
    const options = [...(control as HTMLSelectElement).options];
    return options.filter(option => option.defaultSelected).length === 1 && options.every(option => option.selected === option.defaultSelected);
  }
  const field = control as HTMLInputElement;
  return field.value === field.defaultValue && field.checked === field.defaultChecked && !field.files?.length;
}

/** Changes only the given fields of the account's own profile, through the form HN shows there. */
export function saveProfile(doc: Document, args: Record<string, unknown> | undefined): CommandSteps {
  const owner = args?.account;
  const box = doc.querySelector("#bigbox");
  const own = box && ownControls(box);
  if (typeof owner !== "string" || !own || !entityPage(doc)) throw Error("No profile form");
  const { form, controls } = own;
  const changes = (Object.keys(OWN_FIELDS) as OwnField[]).filter(field => args![field] !== undefined);
  for (const field of changes) {
    const value = args![field];
    if (typeof value !== "string" || !allowedValue(field, value) || !controls.has(field)) throw Error("Review your profile");
  }
  if (!changes.length) throw Error("Nothing to change");
  const css = (field: OwnField) => `#bigbox form [name="${CSS.escape(controls.get(field)!.getAttribute("name")!)}"]`;
  const unique = changes.every(field => doc.querySelectorAll(css(field)).length === 1);
  const current = () => account(doc) === owner && doc.location.origin === ORIGIN && doc.location.pathname === "/user" &&
    new URL(doc.location.href).searchParams.get("id") === owner && form.isConnected && form.method === "post" &&
    form.action === ORIGIN + "/xuser" && doc.querySelectorAll("#bigbox form").length === 1;
  // Whatever is not being changed must still be what HN sent, or the form would carry it along. That includes
  // fields this applet does not know.
  const changing = new Set<Element>(changes.map(field => controls.get(field)!));
  const untouched = () => [...form.elements].every(control =>
    !["INPUT", "SELECT", "TEXTAREA"].includes(control.tagName) || changing.has(control) || untyped(control));
  if (!unique || !current() || !untouched()) throw Error("The profile form changed");
  return {
    steps: [
      ...changes.map(field => controls.get(field)!.tagName === "SELECT"
        ? { op: "select" as const, target: { css: css(field) }, values: [args![field] as string] }
        : { op: "fill" as const, target: { css: css(field) }, value: args![field] as string }),
      { op: "submit", target: { css: "#bigbox form" } },
    ],
    guard: (target, index) => current() && untouched() &&
      (index < changes.length ? target === controls.get(changes[index])
        : target === form && changes.every(field => controls.get(field)!.value === args![field])),
    navigates: true,
  };
}
