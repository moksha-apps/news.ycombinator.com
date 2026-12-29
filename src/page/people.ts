import type { FeedLoad } from "@nirvanacp/moksha/page";
import { account, comment } from "../adapter/read.ts";
import { head } from "../adapter/item.ts";
import { profile } from "../adapter/user.ts";
import { ORIGIN, validItemId, validUserName } from "../model.ts";
import { formClean } from "./forms.ts";
import { documentId } from "./hn.ts";

async function pageOf(path: string, signal: AbortSignal) {
  const response = await fetch(new URL(path, ORIGIN), { signal, mode: "same-origin", redirect: "error", cache: "no-store" });
  if (!response.ok) throw Error("Page unavailable");
  return new DOMParser().parseFromString(await response.text(), "text/html");
}

/** Waits a moment for a page that is still coming in. */
const whole = (signal: AbortSignal) => new Promise<void>(done => {
  if (document.readyState === "complete") return done();
  const end = () => { clearTimeout(timer); removeEventListener("load", end); signal.removeEventListener("abort", end); done(); };
  const timer = setTimeout(end, 1500);
  addEventListener("load", end);
  signal.addEventListener("abort", end);
});

/** The submit pages name nobody. Then the page that is fetched has to prove the account by itself. */
export const mayBe = (owner: string) => [null, owner].includes(account(document));

const personal = /^(?:can[A-Z].*|voted|downvoted|flagged|vouched|own|seenBy)$/;

/** What anyone may read of a fetched row. Its page is not the open one, whose account was proven. */
const publicOf = <T extends object>(row: T | null) =>
  row && Object.fromEntries(Object.entries(row).filter(([key]) => !personal.test(key)));

/**
 * Reads about one person beside the page that is open: `["profile", name, visit]` is the
 * signed-in account's own profile, `["latest", name, visit]` anybody's newest comment and
 * `["item", id, visit, owner]` one story with its text or one comment, read as `owner`.
 * `["points", name, visit]` is what anybody's profile says about their karma. Nothing else on it is read.
 * `["form", "", visit]` fetches nothing. It says whether the open page holds words that leaving would lose, and which
 * document that is about.
 */
export const loadPerson: FeedLoad = async (key, signal, feed) => {
  const [part, name, , owner] = JSON.parse(key);
  if (part === "form") {
    await whole(signal);
    const clean = formClean(document);
    if (signal.aborted) return;
    if (clean === null) throw Error("Page unavailable");
    feed.publish([{ key: "form", value: { clean, page: documentId(document) } }], { complete: true });
    return;
  }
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
  } else if (part === "points") {
    const page = await pageOf("/user?id=" + name, signal);
    const box = page.querySelector("#bigbox");
    const person = box && profile.read(box);
    if (signal.aborted) return;
    if (!person || person.name !== name || !/^\d{1,9}$/.test(person.karma ?? "")) throw Error("Page unavailable");
    feed.publish([{ key: name, value: { name, karma: person.karma } }], { complete: true });
  } else if (part === "item") {
    if (!validUserName(owner) || !mayBe(owner)) throw Error("Check the current account");
    const page = await pageOf("/item?id=" + name, signal);
    const table = page.querySelector("table.fatitem");
    const item = table && head.read(table);
    if (signal.aborted) return;
    if (account(page) !== owner || !mayBe(owner) || !item || (item.story ?? item.comment)?.id !== name) throw Error("Check the current account");
    feed.publish([{ key: name, value: { story: publicOf(item.story), text: item.text, comment: publicOf(item.comment) } }], { complete: true });
  } else if (part === "latest") {
    const page = await pageOf("/threads?id=" + name, signal);
    if (signal.aborted) return;
    if (!page.querySelector("#hnmain")) throw Error("Page unavailable");
    const rows = [...page.querySelectorAll("#hnmain tr.athing")].map(row => comment(row));
    // A row that can't be read could be a newer one of theirs.
    const latest = rows.find(row => !row || row.author === name);
    feed.publish(latest ? [{ key: latest.id, value: publicOf(latest) }] : [], { complete: true });
  } else throw Error("Unknown part");
};
