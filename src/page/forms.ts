import type { CommandSteps } from "@nirvanacp/moksha/page";
import { ORIGIN, TITLE_LIMIT, itemIdOf, validItemId } from "../model.ts";
import { account, loginForm } from "../adapter/read.ts";
import { FORM } from "../adapter/submit.ts";
import { hidesWords, isFixedText, isPlain } from "./fixed.ts";

const fields = ["title", "url", "text"] as const;
type Field = typeof fields[number];

/** What the applet itself put in a field. Those words are in its draft, so leaving the page loses nothing. */
const filled = new WeakMap<Element, string>();
export const remember = (node: Element, words: string) => { filled.set(node, words); };

/**
 * Whether this page can be left without losing anything typed into it, read from its live fields: true when every field
 * holds what came with the page, false when one holds something else. Null means the page cannot say, because it is not
 * whole yet or has a place for words that can't be read from here. The applet asks the person then.
 */
export function formClean(doc: Document): boolean | null {
  if (doc.location.origin !== ORIGIN || doc.readyState !== "complete" || !doc.body || hidesWords(doc)) return null;
  // One of the fixed texts with a field on it is not the text that is known.
  if (isFixedText(doc)) return isPlain(doc) || null;
  if (!doc.querySelector("#hnmain") && !loginForm(doc)) return null;
  // Every field counts, also one of another site's form or of none.
  return ![...doc.querySelectorAll("input, textarea, select")].some(node => {
    if (node.tagName === "SELECT") {
      const { options, selectedIndex, multiple } = node as HTMLSelectElement;
      const marked = [...options];
      return multiple ? marked.some(option => option.selected !== option.defaultSelected)
        : options.length > 0 && selectedIndex !== Math.max(0, marked.findIndex(option => option.defaultSelected));
    }
    const { type, checked, defaultChecked, value, defaultValue } = node as HTMLInputElement;
    if (["hidden", "submit", "button", "reset", "image"].includes(type)) return false;
    if (type === "checkbox" || type === "radio") return checked !== defaultChecked;
    return value !== defaultValue && value !== filled.get(node);
  });
}

function editor(doc: Document) {
  const form = doc.querySelector<HTMLFormElement>(FORM);
  if (!form || doc.location.origin !== ORIGIN || doc.location.pathname !== "/submit" ||
      doc.querySelectorAll(FORM).length !== 1 || form.action !== ORIGIN + "/r" || form.method !== "post") return null;
  return form;
}

function field(form: HTMLFormElement, name: Field) {
  const nodes = form.querySelectorAll<HTMLInputElement | HTMLTextAreaElement>(`[name="${name}"]`);
  const node = nodes[0];
  if (nodes.length !== 1 || node.form !== form || node.disabled || node.readOnly ||
      !["text", "url", "textarea"].includes(node.type)) throw Error("Form changed");
  return node;
}

/**
 * Whether sending [form] sends these words and the site's own two tokens, and nothing else. Every control has to be
 * the only one of its name, belong to this form and be enabled, since a disabled one is left out without a word.
 */
export function sendsOnly(form: HTMLFormElement, args: Record<string, unknown>) {
  const controls = [...form.elements] as HTMLInputElement[];
  const kinds = ["submit", "image", "button", "reset"];
  const buttons = controls.filter(node => node.type === "submit" || node.type === "image");
  if (buttons.length !== 1 || buttons[0].form !== form || buttons[0].matches(":disabled") || buttons[0].name) return false;
  const named = controls.filter(node => node.name && !kinds.includes(node.type) && node.tagName !== "FIELDSET");
  const tokens = ["fnid", "fnop"];
  if (named.length !== fields.length + tokens.length || named.some(node => node.form !== form || node.matches(":disabled"))) return false;
  const only = (name: string) => {
    const nodes = named.filter(node => node.name === name);
    return nodes.length === 1 ? nodes[0] : null;
  };
  return tokens.every(name => { const node = only(name); return node?.type === "hidden" && node.value !== ""; }) &&
    fields.every(name => {
      const node = only(name);
      return !!node && ["text", "url", "textarea"].includes(node.type) && node.value === args[name];
    });
}

export function preparePost(doc: Document, args: Record<string, string>): CommandSteps {
  const form = editor(doc);
  if (!form || !args.account || account(doc) !== args.account || fields.some(name => typeof args[name] !== "string") ||
      !args.title.trim() || args.title.length > TITLE_LIMIT || args.text.length > 10000) throw Error("Review your post");
  if (args.url) {
    const url = new URL(args.url);
    if (!["https:", "http:"].includes(url.protocol) || url.username || url.password) throw Error("Invalid URL");
  }
  const changes = fields.filter(name => {
    const current = field(form, name).value;
    if (current && current !== args[name]) throw Error("Previous draft exists");
    return current !== args[name];
  });
  if (!changes.length) throw Error("Already prepared");
  for (const name of changes) remember(field(form, name), args[name]);
  const current = () => editor(doc) === form && account(doc) === args.account;
  return {
    steps: changes.map(name => ({ op: "fill", target: { css: FORM + " [name=" + name + "]" }, value: args[name] })),
    guard: (target, index) => current() && target === field(form, changes[index]) && !field(form, changes[index]).value,
    until: () => current() && fields.every(name => field(form, name).value === args[name]),
  };
}

// The command already checks exact text in its completion condition. Re-read
// the correct form independently without putting its text in a receipt.
export function formEvidence(doc: Document, args: unknown) {
  const { target, submissionId, attemptId } = (args ?? {}) as Record<string, unknown>;
  if (typeof target !== "string" || doc.location.origin !== ORIGIN || !account(doc)) return null;
  let filled: boolean;
  if (target === "post") {
    const form = editor(doc);
    if (!form) return null;
    filled = !!field(form, "title").value.trim();
  } else {
    const parent = target.slice(6);
    if (!target.startsWith("reply:") || !validItemId(parent) || itemIdOf(doc.location.href) !== parent) return null;
    const nodes = doc.querySelectorAll<HTMLTextAreaElement>("table.fatitem form textarea[name=text]");
    const form = nodes[0]?.form;
    if (nodes.length !== 1 || form?.action !== ORIGIN + "/comment" || form.method !== "post" ||
        form.closest("table.fatitem")?.querySelector("tr.athing")?.id !== parent) return null;
    filled = !!nodes[0].value.trim();
  }
  return { target, submissionId, attemptId, revision: filled ? "1" : "0", accepted: filled };
}
