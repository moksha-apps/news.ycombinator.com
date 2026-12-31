import { mark } from "../adapter/itemActions.ts";
import { shownEvidence, takesBackUpvote, voteControl } from "./evidence.ts";
import { preparePost, formEvidence, sendsOnly } from "./forms.ts";
import { hideInPlace, hideOnce, moderate } from "../adapter/moderation.ts";
import { definePageModule, value } from "@nirvanacp/moksha/page";
import { ORIGIN } from "../model.ts";
import { signOut } from "../adapter/account.ts";
import { loadMore } from "../adapter/feed.ts";
import { infoAccount, infoReady } from "../adapter/info.ts";
import { showComment, showCommentForm, showRest } from "../adapter/item.ts";
import { account, entityPage, hnPage, loginForm, setVoted } from "../adapter/read.ts";
import { searchReady } from "../adapter/search.ts";
import { setField, submit, submitAccount, submitReady } from "../adapter/submit.ts";
import { feedReaders, start } from "./start.ts";
import { prepareReply } from "./reply.ts";
import { documentId } from "./hn.ts";

/**
 * What the page shows about the account: the name while signed in, `false` while signed out and
 * `null` on a page that says nothing, such as the search site or a page still loading.
 */
export function accountEvidence(doc: Document): string | false | null {
  const href = doc.location?.href ?? "";
  let url: URL;
  try { url = new URL(href); } catch { return null; }
  if (url.origin !== ORIGIN || doc.readyState === "loading") return null;
  // HN's bare login page has no top bar, so the form itself says the person is signed out.
  if (loginForm(doc)) return false;
  if (url.pathname === "/submit" || url.pathname === "/r") return account(doc) ?? submitAccount(doc);
  return infoAccount(doc);
}

/**
 * The page module the applet ships (`build.page`): the feeds `start` publishes from each page, the
 * value readers the router and the account watch read, and the commands the screens invoke. Every
 * read stays inside the page it runs in; HN's own links and forms carry the account's tokens,
 * which never leave it. The adapter's DOM readers are registered only in `src/page.ts`, for the
 * adapter tests; the screens read the feeds.
 */
export default definePageModule({
  start,
  readers: {
    ...feedReaders,
    "ready.hn": value(hnPage),
    "ready.item": value(entityPage),
    "ready.info": value(infoReady),
    "ready.submit": value(submitReady),
    "ready.search": value(searchReady),
    account: value(accountEvidence),
    toggleEvidence: value(shownEvidence),
    formEvidence: value(formEvidence),
    signedOut: value(doc => accountEvidence(doc) === false),
  },
  allowCommand(doc, name, args) {
    if (!["setFavorite", "setDownvoted", "setCommentFlagged", "setVouched", "setHidden", "setFlagged", "prepareReply", "preparePost", "setField", "setVoted", "submit", "signOut"].includes(name)) return true;
    const owner = (args as { account?: unknown } | null)?.account;
    // Only the front page has a Hide link that the site handles in place. It has to be the document the person saw it in.
    // Nothing takes a Hide back from here.
    if (name === "setHidden") {
      const { id, undo, page } = args as { id?: unknown; undo?: unknown; page?: unknown };
      if (undo !== false || page !== documentId(doc) || !hideInPlace(doc, id)) return false;
    }
    return typeof owner === "string" && owner.length > 0 && accountEvidence(doc) === owner;
  },
  commands: {
    setFavorite: ({ document }, args) => mark(document, args, "favorite"),
    setDownvoted: ({ document }, args) => mark(document, args, "downvote"),
    setCommentFlagged: ({ document }, args) => mark(document, args, "flagComment"),
    setVouched: ({ document }, args) => mark(document, args, "vouch"),
    // Without the name of a document this only looks, or it is refused above.
    setHidden: ({ document }, args) => typeof args?.page !== "string" ? moderate(document, args, "hide")
      : hideOnce(document, args, () => args.page === documentId(document) && accountEvidence(document) === args.account),
    setFlagged: ({ document }, args) => moderate(document, args, "flag"),
    preparePost: ({ document }, args) => preparePost(document, args),
    prepareReply: ({ document }, args) => prepareReply(document, args),
    setVoted: ({ document }, args) => {
      const account = args?.account;
      const same = () => typeof account === "string" && accountEvidence(document) === account;
      const result = setVoted(document, args);
      if (!("steps" in result)) return result;
      const direction = args.voted ? "up" : "un";
      const link = document.getElementById(direction + "_" + args.id);
      const href = link?.getAttribute("href");
      return {
        ...result,
        guard: (target: Element | null) => {
          if (!same() || !link || target !== link || !link.isConnected || link.getAttribute("href") !== href) return false;
          const offered = voteControl(document, args.id);
          if (direction === "un" && !takesBackUpvote(link)) return false;
          return offered?.link === link && offered.direction === direction;
        },
      };
    },
    loadMore: () => loadMore(),
    showRest: ({ document }, args) => showRest(document, args),
    showCommentForm: ({ document }, args) => showCommentForm(document, args),
    showComment: ({ document }, args) => showComment(document, args),
    setField: ({ document }, args) => {
      const result = setField(document, args);
      if (!("steps" in result)) return result;
      return { ...result, guard: () => typeof args.account === "string" && accountEvidence(document) === args.account };
    },
    submit: ({ document }, args) => {
      const form = document.querySelector<HTMLFormElement>("form[action='/r']");
      if (args === undefined) throw Error("Confirmation required");
      if (!form || !args?.title) throw new Error("No pending submission");
      const matches = () => typeof args.account === "string" && accountEvidence(document) === args.account && form.isConnected && document.location.origin === ORIGIN &&
        form.method === "post" && form.action === ORIGIN + "/r" && document.location.pathname === "/submit" &&
        document.querySelectorAll("form[action='/r']").length === 1 && sendsOnly(form, args);
      if (!matches()) throw new Error("The form changed");
      return { ...submit(document), guard: matches };
    },
    signOut: ({ document }, args) => {
      const result = signOut(document);
      if (!("steps" in result) || args === undefined) return result;
      const link = document.querySelector("a#logout");
      const href = link?.getAttribute("href");
      if (!href) throw Error("No logout destination");
      const url = new URL(href, document.location.href);
      if (url.origin !== ORIGIN || url.pathname !== "/logout" || !url.searchParams.get("auth") ||
          url.searchParams.getAll("auth").length !== 1 || url.username || url.password) throw Error("Invalid logout destination");
      return { ...result, guard: (target: Element | null) => !!link && target === link && link.isConnected &&
        link.getAttribute("href") === href && new URL(href, document.baseURI).href === url.href &&
        document.querySelectorAll("a#logout").length === 1 && typeof args.account === "string" &&
        accountEvidence(document) === args.account };
    },
  },
});
