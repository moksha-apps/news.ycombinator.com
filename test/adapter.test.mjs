// Runs the page module's readers and commands on small hand-written pages shaped like Hacker News.
// The markup keeps only what the readers read; ids, names and tokens are made up.
import assert from "node:assert/strict";
import { test } from "node:test";
import { parseHTML } from "linkedom";
import { submit } from "../src/adapter/submit.ts";
import module from "../src/page.ts";
import { showComment, threadParts } from "../src/adapter/item.ts";
import { ageText, publishedAt, COMMENT_TEXT_MAX, fitComment, linkify, story as readStory } from "../src/adapter/read.ts";
import { publishHn } from "../src/page/hn.ts";
import { FEEDS, THREAD_MAX, threadPartKey } from "../src/shared/feeds.ts";

const layout = (body, { me = "alice" } = {}) => `<!doctype html><html><body><center><table id="hnmain"><tbody>
<tr><td><span class="pagetop"><b class="hnname"><a href="news">Hacker News</a></b></span>
<span class="pagetop">${me ? `<a id="me" href="user?id=${me}">${me}</a> | <a id="logout" href="logout?auth=t0&amp;goto=news">logout</a>` : `<a href="login?goto=news">login</a>`}</span></td></tr>
<tr id="bigbox"><td>${body}</td></tr>
</tbody></table></center></body></html>`;

const storyRows = (id, { rank, title, href, site, score, user, voted = false, signedIn = true, comments = "12&nbsp;comments" }) => `
<tr class="athing submission" id="${id}">
  <td class="title"><span class="rank">${rank}.</span></td>
  <td class="votelinks"><center>${signedIn
    ? `<a id="up_${id}" class="clicky${voted ? " nosee" : ""}" href="vote?id=${id}&amp;how=up&amp;auth=tok${id}&amp;goto=news"><div class="votearrow" title="upvote"></div></a>`
    : `<a id="up_${id}" href="vote?id=${id}&amp;how=up&amp;goto=news"><div class="votearrow" title="upvote"></div></a>`}</center></td>
  <td class="title"><span class="titleline"><a href="${href}">${title}</a>${site ? ` <span class="sitebit comhead">(<a href="from?site=${site}"><span class="sitestr">${site}</span></a>)</span>` : ""}</span></td>
</tr>
<tr><td colspan="2"></td><td class="subtext"><span class="subline">
  <span class="score" id="score_${id}">${score}</span> by <a href="user?id=${user}" class="hnuser">${user}</a>
  <span class="age" title="2026-11-08T08:00:00"><a href="item?id=${id}">3 hours ago</a></span>
  ${voted ? `| <a id="un_${id}" class="clicky" href="vote?id=${id}&amp;how=un&amp;auth=tok${id}&amp;goto=news">unvote</a>` : ""}
  | <a href="hide?id=${id}&amp;goto=news">hide</a> | <a href="item?id=${id}">${comments}</a>
</span></td></tr>
<tr class="spacer" style="height:5px"></tr>`;

const feedPage = ({ signedIn = true } = {}) => layout(`<table><tbody>
${storyRows("1001", { rank: 1, title: "A  story\n about parsers", href: "https://example.com/parsers", site: "example.com", score: "120 points", user: "bob", signedIn })}
${storyRows("1002", { rank: 2, title: "Ask HN: Text posts?", href: "item?id=1002", score: "40 points", user: "carol", voted: signedIn, signedIn, comments: "discuss" })}
<tr class="morespace"></tr><tr><td colspan="2"></td><td class="title"><a href="?p=2" class="morelink" rel="next">More</a></td></tr>
</tbody></table>`, { me: signedIn ? "alice" : null });

const commentRow = (id, { indent, parent, user, text, voted = false, userClass = true }) => `
<tr class="athing comtr" id="${id}"><td><table><tbody><tr>
  <td class="ind" indent="${indent}"><img src="s.gif" height="1" width="${indent * 40}"></td>
  <td class="votelinks"><center><a id="up_${id}" class="clicky${voted ? " nosee" : ""}" href="vote?id=${id}&amp;how=up&amp;auth=tok${id}&amp;goto=item%3Fid%3D2001"><div class="votearrow"></div></a></center></td>
  <td class="default"><div style="margin-top:2px; margin-bottom:-10px;"><span class="comhead">
    <a href="user?id=${user}"${userClass ? ' class="hnuser"' : ""}>${user}</a> <span class="age"><a href="item?id=${id}">1 hour ago</a></span>
    ${voted ? `<span id="unv_${id}"> | <a id="un_${id}" class="clicky" href="vote?id=${id}&amp;how=un&amp;auth=tok${id}">unvote</a></span>` : ""}
    <span class="navs">${parent ? ` | <a href="#${parent}" class="clicky">parent</a>` : ""} | <a href="#${id}" class="clicky">next</a> <a class="togg clicky" n="1" href="javascript:void(0)">[–]</a></span>
  </span></div><br><div class="comment"><div class="commtext c00">${text}</div>
  <div class="reply"><p><font size="1"><u><a href="reply?id=${id}&amp;goto=item%3Fid%3D2001%23${id}">reply</a></u></font></p></div></div></td>
</tr></tbody></table></td></tr>`;

const itemPage = () => layout(`<table class="fatitem"><tbody>
${storyRows("2001", { rank: "", title: "Show HN: A thread", href: "https://example.org/", site: "example.org", score: "8 points", user: "dave" })}
<tr><td colspan="2"></td><td><div class="toptext">Hello <i>there</i>.<p>See <a href="https://example.org/docs">docs</a>.</p></div></td></tr>
<tr><td colspan="2"></td><td><form action="comment" method="post"><input type="hidden" name="parent" value="2001"><textarea name="text"></textarea><input type="submit" value="add comment"></form></td></tr>
</tbody></table><br><table class="comment-tree"><tbody>
${commentRow("3001", { indent: 0, user: "erin", text: "Top level <code>code</code>" })}
${commentRow("3002", { indent: 1, parent: "3001", user: "frank", text: "A reply", voted: true })}
${commentRow("3003", { indent: 0, user: "grace", text: "Another one", userClass: false })}
</tbody></table><a href="item?id=2001&amp;p=2" class="morelink" rel="next">More</a>`);

const userPage = () => layout(`<table><tbody>
<tr class="athing"><td valign="top">user:</td><td timestamp="1"><a href="user?id=bob" class="hnuser">bob</a></td></tr>
<tr><td valign="top">created:</td><td><a href="front?day=2010-01-01&amp;birth=bob">January 1, 2010</a></td></tr>
<tr><td valign="top">karma:</td><td>4242</td></tr>
<tr><td valign="top">about:</td><td style="overflow:hidden;">Writes <i>parsers</i>.</td></tr>
<tr><td></td><td><a href="submitted?id=bob"><u>submissions</u></a></td></tr>
</tbody></table>`);

const parse = (html, url) => {
  const doc = parseHTML(html).document;
  if (url) Object.defineProperty(doc, "location", { value: new URL(url) });
  return doc;
};

const { readers, commands } = module;
const read = (name, doc) => readers[name].read(doc);
const call = (name, doc, args) => commands[name]({ document: doc, url: doc.location?.href ?? "", element: null, args }, args);

/** Reads a list reader the way the page agent does: items under the root, each with its key and data. */
function readList(doc, name) {
  const reader = readers[name];
  const root = doc.querySelector(reader.root);
  if (!root) return [];
  return [...root.querySelectorAll(reader.items)].map(item => ({ key: reader.key(item), data: reader.read(item), item }));
}

/** Reads a one reader: its root's data, or null without a root. */
function readOne(doc, name) {
  const reader = readers[name];
  const root = doc.querySelector(reader.root);
  return root ? reader.read(root) : null;
}

test("pages are ready on HN's layout only", () => {
  assert.equal(read("ready.hn", parse(feedPage())), true);
  assert.equal(read("ready.hn", parse("<html><body>Sorry.</body></html>")), false);
});

test("the account reader reports the name, false when signed out, and null without evidence", () => {
  assert.equal(read("account", parse(feedPage(), "https://news.ycombinator.com/")), "alice");
  assert.equal(read("account", parse(feedPage({ signedIn: false }), "https://news.ycombinator.com/")), false);
  assert.equal(read("signedOut", parse(feedPage({ signedIn: false }), "https://news.ycombinator.com/")), true);
  assert.equal(read("account", parse(feedPage(), "https://hn.algolia.com/?query=x")), null, "the search site shows no account");
  assert.equal(read("account", parse(feedPage())), null, "a page without a URL says nothing");
});

test("directory pages use their own keyed feeds and never replace the public launch list", () => {
  for (const key of ["/active", "/front?day=2026-12-01", "/submitted?id=whoishiring", "/pool", "/classic"]) {
    const doc = parse(feedPage({ signedIn: false }), "https://news.ycombinator.com" + key);
    const lists = new Map();
    publishHn({ feed: (name, page) => ({ set() {}, publish: rows => lists.set(name, { page, rows }) }) }, doc, key);
    assert.equal(lists.has(FEEDS.front), false);
    assert.equal(lists.get(FEEDS.stories).page, key);
    assert.deepEqual(lists.get(FEEDS.stories).rows.map(row => row.key), ["1001", "1002"]);
  }
});

test("feed stories are keyed by item id and read their subtext row", () => {
  const doc = parse(feedPage());
  const stories = readList(doc, "stories");
  assert.deepEqual(stories.map(story => story.key), ["1001", "1002"]);
  assert.deepEqual(stories[0].data, {
    id: "1001", title: "A story about parsers", articleUrl: "https://example.com/parsers", domain: "example.com",
    submitter: "bob", score: "120 points", age: "3 hours ago", publishedAt: Date.parse("2026-11-08T08:00:00Z") / 1000, comments: "12 comments", rank: "1",
    canVote: true, voted: false,
  });
  assert.equal(stories[1].data.articleUrl, null, "a text post links to its own discussion");
  assert.equal(stories[1].data.comments, "discuss");
  assert.deepEqual([stories[1].data.canVote, stories[1].data.voted], [false, true]);
  // The extent is the subtext row, so a vote changing it re-reads the story.
  const extent = readers.stories.extent(stories[0].item);
  assert.ok(extent[0].querySelector(".subtext"));
  // Vote tokens stay in the page.
  assert.doesNotMatch(JSON.stringify(stories.map(story => story.data)), /auth|tok/);
});

test("a story's site is HN's own text, path segment included, or the bare host where HN shows none", () => {
  const doc = parse(layout(`<table><tbody>
${storyRows("1101", { rank: 1, title: "A post", href: "https://twitter.com/i/web/status/1", site: "twitter.com/i", score: "5 points", user: "bob" })}
${storyRows("1102", { rank: 2, title: "A repo", href: "https://github.com/someone/thing", site: "github.com/someone", score: "5 points", user: "bob" })}
${storyRows("1103", { rank: 3, title: "No site text", href: "https://www.example.net/page", score: "5 points", user: "bob" })}
</tbody></table>`));
  const rows = [...doc.querySelectorAll("tr.athing")].map(row => readStory(row));
  assert.deepEqual(rows.map(row => row.domain), ["twitter.com/i", "github.com/someone", "example.net"]);
});

test("the feed's more link and loadMore", () => {
  const doc = parse(feedPage());
  assert.deepEqual(readOne(doc, "more"), { url: "https://news.ycombinator.com/?p=2" });
  assert.deepEqual(call("loadMore", doc), { steps: [{ op: "click", target: { css: "a.morelink" } }], navigates: true });
});

test("setVoted clicks HN's vote link and waits for the page to show the vote", () => {
  const doc = parse(feedPage());
  const up = call("setVoted", doc, { id: "1001", voted: true });
  assert.deepEqual(up.steps, [{ op: "click", target: { css: '[id="up_1001"]' } }]);
  assert.equal(up.until(doc), false);
  doc.querySelector('[id="up_1001"]').classList.add("nosee");
  assert.equal(up.until(doc), true);
  assert.deepEqual(call("setVoted", doc, { id: "1001", voted: true }), { satisfied: true });
  assert.deepEqual(call("setVoted", doc, { id: "1002", voted: false }).steps, [{ op: "click", target: { css: '[id="un_1002"]' } }]);
  assert.throws(() => call("setVoted", doc, { id: "1001" }), /voted: boolean/);
  assert.throws(() => call("setVoted", doc, { id: "x]", voted: true }), /Not a Hacker News item/);
});

test("setVoted refuses when HN shows no vote link to click", () => {
  const doc = parse(feedPage({ signedIn: false }));
  const [first] = readList(doc, "stories");
  assert.equal(first.data.canVote, true, "HN shows arrows to signed-out readers; the screen hides them");
  assert.deepEqual(call("setVoted", doc, { id: "1001", voted: false }), { satisfied: true });
  first.item.querySelector('[id="up_1001"]').remove();
  assert.throws(() => call("setVoted", doc, { id: "1001", voted: true }), /cannot be upvoted/);
});

test("an item page reads its head, a keyed thread with parents and depths, and its more link", () => {
  const doc = parse(itemPage());
  const head = readOne(doc, "story");
  assert.equal(head.story.title, "Show HN: A thread");
  assert.equal(head.comment, null);
  assert.equal(head.canComment, true);
  assert.deepEqual(head.text.map(part => part.text), ["Hello ", "there", ".", "\n\n", "See ", "docs", "."]);
  assert.equal(head.text[5].href, "https://example.org/docs");

  const comments = readList(doc, "item.comments");
  assert.deepEqual(comments.map(entry => [entry.key, entry.data.depth, entry.data.parent]),
    [["3001", 0, null], ["3002", 1, "3001"], ["3003", 0, null]]);
  const reply = comments[1].data;
  assert.equal(reply.author, "frank");
  assert.equal(comments[2].data.author, "grace", "the user link names the author without .hnuser");
  assert.deepEqual([reply.canVote, reply.voted, reply.canReply], [false, true, true]);
  assert.deepEqual(reply.links, [], "thread rows carry no navigation links");
  assert.deepEqual(comments[0].data.parts, [{ text: "Top level " }, { text: "code", code: true }]);
  assert.deepEqual(readOne(doc, "more"), { url: "https://news.ycombinator.com/item?id=2001&p=2" });
  assert.equal(readOne(doc, "rest"), null, "a short thread has nothing left on HN's page");

  assert.deepEqual(call("setVoted", doc, { id: "3001", voted: true }).steps, [{ op: "click", target: { css: '[id="up_3001"]' } }]);
  assert.deepEqual(call("setVoted", doc, { id: "2001", voted: true }).steps, [{ op: "click", target: { css: '[id="up_2001"]' } }]);
});

// A thread page with `count` comments; every third one is a reply to the one before it.
const longThread = count => layout(`<table class="fatitem"><tbody>
${storyRows("2001", { rank: "", title: "Show HN: A thread", href: "https://example.org/", site: "example.org", score: "8 points", user: "dave" })}
</tbody></table><br><table class="comment-tree"><tbody>
${Array.from({ length: count }, (_, index) => commentRow(String(5000 + index), index % 3 === 2
    ? { indent: 1, parent: String(5000 + index - 1), user: "erin", text: `Reply ${index}` }
    : { indent: 0, user: "frank", text: `Comment ${index}` })).join("")}
</tbody></table>`);

test("a long thread splits into parts in page order, within the count and byte limits", () => {
  const tree = parse(longThread(7)).querySelector("table.comment-tree");
  const split = threadParts(tree, { max: 3, parts: 2 });
  assert.deepEqual(split.parts.map(part => part.map(entry => entry.key)), [["5000", "5001", "5002"], ["5003", "5004", "5005"]]);
  assert.equal(split.total, 6);
  assert.deepEqual(split.rest, { count: 1, after: "5005" }, "the comments past the last part stay on HN's page");
  assert.deepEqual(threadParts(tree, { max: 3, parts: 3 }).parts.map(part => part.length), [3, 3, 1]);
  assert.equal(threadParts(tree, { max: 3, parts: 3 }).rest, null);
  // A part also ends before its JSON passes the byte limit.
  const one = JSON.stringify(split.parts[0][0]).length + 1;
  assert.deepEqual(threadParts(tree, { max: 10, bytes: 2 + one * 2 + 4, parts: 4 }).parts.map(part => part.length), [2, 2, 2, 1]);
  assert.deepEqual(threadParts(parse(itemPage()).querySelector("table.comment-tree")).parts.map(part => part.length), [3]);
});

test("a comment past a record's byte limit is published cut and marked, never dropped", () => {
  // 400 links with long addresses: little text, but far more JSON than one record may hold.
  const links = Array.from({ length: 400 }, (_, index) => `<a href="https://example.com/${"p".repeat(200)}/${index}">x</a>`).join(" ");
  const html = layout(`<table class="fatitem"><tbody></tbody></table><br><table class="comment-tree"><tbody>
${commentRow("6001", { indent: 0, user: "erin", text: "Short one" })}
${commentRow("6002", { indent: 0, user: "frank", text: links })}
${commentRow("6003", { indent: 0, user: "grace", text: "y".repeat(COMMENT_TEXT_MAX + 500) })}
</tbody></table>`);
  const tree = parse(html).querySelector("table.comment-tree");
  const split = threadParts(tree);
  assert.deepEqual(split.parts[0].map(entry => entry.key), ["6001", "6002", "6003"]);
  assert.equal(split.total, 3);
  const [short, wide, long] = split.parts[0].map(entry => entry.value);
  assert.equal(short.tooLong, undefined);
  assert.equal(wide.tooLong, true);
  const record = Buffer.byteLength(JSON.stringify({ key: "6002", data: wide }));
  assert.ok(record <= 48_000 && record > 40_000, `the cut comment keeps as much as fits: ${record} bytes`);
  assert.equal(wide.parts[0].href.startsWith("https://example.com/"), true);
  // A text past the characters the applet reads is cut there and marked too.
  assert.equal(long.tooLong, true);
  assert.equal(long.parts.reduce((length, part) => length + part.text.length, 0), COMMENT_TEXT_MAX);
  // A comment that fits is the same object, and the cut never splits a character.
  assert.equal(fitComment(short), short);
  const emoji = fitComment({ ...short, parts: [{ text: "\u{1F600}".repeat(20) }] }, 200);
  assert.equal(emoji.tooLong, true);
  assert.ok(Buffer.byteLength(JSON.stringify({ key: emoji.id, data: emoji })) <= 200);
  assert.doesNotMatch(emoji.parts.map(part => part.text).join(""), /[\ud800-\udbff](?![\udc00-\udfff])/);
  // The website shows such a comment: HN's page scrolls to its row first.
  assert.equal(showComment(parse(html), { id: "6002" }).satisfied, undefined);
  assert.throws(() => showComment(parse(html), { id: "x" }));
});

test("an item page publishes each part of its thread under its own key, and says how many", () => {
  const doc = parse(longThread(THREAD_MAX + 50), "https://news.ycombinator.com/item?id=2001");
  const published = new Map();
  const page = {
    feed: (name, key) => ({
      publish: (records, options) => published.set(`${name} ${key}`, { records, options }),
      set: value => published.set(`${name} ${key ?? ""}`, { value }),
    }),
  };
  publishHn(page, doc, "/item?id=2001");
  const item = published.get(`${FEEDS.item} /item?id=2001`).value;
  assert.deepEqual([item.parts, item.total, item.rest, item.more], [2, THREAD_MAX + 50, null, null]);
  const first = published.get(`${FEEDS.thread} ${threadPartKey("/item?id=2001", 0)}`);
  const second = published.get(`${FEEDS.thread} ${threadPartKey("/item?id=2001", 1)}`);
  assert.equal(threadPartKey("/item?id=2001", 1), "/item?id=2001#1");
  assert.deepEqual([first.records.length, first.options.complete], [THREAD_MAX, false]);
  assert.deepEqual([second.records.length, second.options.complete], [50, true], "the last part completes the thread");
  assert.equal(second.records[0].key, String(5000 + THREAD_MAX), "the second part continues in page order");
});

test("an age under a minute reads as just now", () => {
  assert.deepEqual(["0 minutes ago", "12 seconds ago", "1 minute ago", " 3 hours  ago", ""].map(ageText),
    ["just now", "just now", "1 minute ago", "3 hours ago", null]);
});

test("plain web addresses in a profile's About become links", () => {
  assert.deepEqual(linkify([{ text: "See https://example.org/a. Or http://x.test" }, { text: "docs", href: "https://example.org/docs" }]), [
    { text: "See " }, { text: "https://example.org/a", href: "https://example.org/a" }, { text: ". Or " },
    { text: "http://x.test", href: "http://x.test/" }, { text: "docs", href: "https://example.org/docs" },
  ]);
  assert.deepEqual(linkify([{ text: "no links", em: true }]), [{ text: "no links", em: true }]);
});

test("a user page reads the profile table", () => {
  assert.deepEqual(readOne(parse(userPage()), "profile"), {
    name: "bob", created: "January 1, 2010", karma: "4242",
    about: [{ text: "Writes " }, { text: "parsers", em: true }, { text: "." }],
  });
});

// Signed out, HN serves a bare page without its layout: a login form with no action, which posts back to the URL.
const submitPage = ({ form = true, message = "" } = {}) => form
  ? layout(`${message}<form action="/r" method="post"><input type="hidden" name="fnid" value="tok"><input type="hidden" name="fnop" value="submit-page">
<table><tbody><tr><td>title</td><td><input type="text" name="title" value="Draft"></td></tr>
<tr><td>url</td><td><input type="url" name="url" value=""></td></tr>
<tr><td>text</td><td><textarea name="text">Body</textarea></td></tr>
<tr><td></td><td><input type="submit" value="submit"></td></tr></tbody></table></form><script>tlen()</script>`, { me: null })
  : `<html><head></head><body>You have to be logged in to submit.<br><br><b>Login</b><br><br>
<form method="post"><input type="hidden" name="goto" value="submit"><table border="0"><tr><td>username:</td><td><input type="text" name="acct"></td></tr>
<tr><td>password:</td><td><input type="password" name="pw"></td></tr></table><br><input type="submit" value="login"></form></body></html>`;

test("the submit page reads HN's form and the message above it", () => {
  assert.deepEqual(readOne(parse(submitPage()), "form"), { title: "Draft", url: "", text: "Body", error: null });
  const rejected = readOne(parse(submitPage({ message: "That's not a valid url." })), "form");
  assert.equal(rejected.error, "That's not a valid url.");
  // The page has no top bar; the form says nothing about the account, and HN's login form means signed out.
  assert.equal(read("account", parse(submitPage(), "https://news.ycombinator.com/submit")), null);
  assert.equal(read("account", parse(submitPage({ form: false }), "https://news.ycombinator.com/submit")), false);
});

test("setField fills one of HN's fields and submit posts HN's form", () => {
  const doc = parse(submitPage());
  assert.deepEqual(call("setField", doc, { name: "title", value: "Draft" }), { satisfied: true });
  const fill = call("setField", doc, { name: "url", value: "https://example.com" });
  assert.deepEqual(fill.steps, [{ op: "fill", target: { css: "form[action='/r'] [name='url']" }, value: "https://example.com" }]);
  assert.throws(() => call("setField", doc, { name: "fnid", value: "x" }));
  assert.throws(() => call("setField", doc, { name: "title", value: "x".repeat(81) }));
  assert.throws(() => call("submit", doc), /Confirmation required/);
  assert.deepEqual(submit(doc), { steps: [{ op: "submit", target: { css: "form[action='/r']" } }], navigates: true });
  assert.throws(() => submit(parse(submitPage({ form: false }))), /no submit form/);
});

test("the account page reads the name and karma, and signOut follows HN's logout link", () => {
  const doc = parse(layout("").replace("</a> | <a id=\"logout\"", '</a> (<span id="karma">7</span>) | <a id="logout"'));
  assert.deepEqual(readOne(doc, "account.profile"), { name: "alice", karma: "7" });
  assert.deepEqual(call("signOut", doc), { steps: [{ op: "click", target: { css: "a#logout" } }], navigates: true });
  const out = parse(layout("", { me: null }));
  assert.equal(readOne(out, "account.profile"), null);
  assert.deepEqual(call("signOut", out), { satisfied: true });
});

test("information pages read their text, and only HN's layout shows the account", () => {
  const guidelines = parse(`<html><head><title>Hacker News Guidelines</title></head><body><center><table><tr><td><b>Hacker News Guidelines</b></td></tr><tr><td><br><br>
<p>Be kind. Don't
be snarky.</p><p> </p><p><i>Thanks</i> <b>all</b>.</p></td></tr></table></center></body></html>`, "https://news.ycombinator.com/newsguidelines.html");
  assert.equal(read("ready.info", guidelines), true);
  assert.equal(read("account", guidelines), null);
  assert.equal(read("account", parse(feedPage(), "https://news.ycombinator.com/lists")), "alice");
  const sections = readOne(guidelines, "sections");
  assert.equal(sections.title, "Hacker News Guidelines");
  // One break per run, wrapped lines joined, the repeated title dropped, spaces between words kept.
  assert.deepEqual(sections.parts, [
    { text: "Be kind. Don't be snarky." }, { text: "\n\n" },
    { text: "Thanks", em: true }, { text: " " }, { text: "all", strong: true }, { text: "." },
  ]);
});

test("vote evidence needs the opposite signed link for this item", async () => {
  const { toggleEvidence } = await import("../src/page/evidence.ts");
  const doc = parse(feedPage(), "https://news.ycombinator.com/");
  const input = { target: "vote:1001", submissionId: "s", attemptId: "a" };
  assert.deepEqual(toggleEvidence(doc, input), { ...input, revision: "0", accepted: false });
  const arrow = doc.querySelector("#up_1001");
  arrow.classList.add("nosee");
  assert.equal(toggleEvidence(doc, input), null);
  const undo = doc.createElement("a");
  undo.id = "un_1001";
  undo.setAttribute("href", "vote?id=1001&how=un&auth=fixture");
  arrow.after(undo);
  undo.classList.add("nosee");
  arrow.classList.remove("nosee");
  assert.equal(readStory(doc.querySelector("tr.athing")).voted, false);
  undo.classList.remove("nosee");
  arrow.classList.add("nosee");
  assert.deepEqual(toggleEvidence(doc, input), { ...input, revision: "1", accepted: true });
  assert.equal(toggleEvidence(doc, { target: "unvote:1001" }).revision, "0");
  undo.setAttribute("href", "https://example.org/vote?id=1001&how=un&auth=fixture");
  assert.equal(toggleEvidence(doc, input), null);
  undo.setAttribute("href", "vote?id=1001&id=2001&how=un&auth=fixture");
  assert.equal(toggleEvidence(doc, input), null);
  doc.querySelector("#me").remove();
  assert.equal(toggleEvidence(doc, input), null);
});

test("a rejected post exposes no form values to the original editor", () => {
  const doc = parse(submitPage({ message: "Try again" }), "https://news.ycombinator.com/r");
  const data = new Map();
  publishHn({ feed: (name, key) => ({ set: value => data.set(key, value) }) }, doc, "/r");
  assert.deepEqual(data.get("/submit"), { rejected: true });
  assert.deepEqual(data.get("/r"), { unidentified: true });
});

test("refuse a substituted sign-out link", () => {
  const doc = parse(layout("").replace("logout?auth=", "https://example.org/logout?auth="),
    "https://news.ycombinator.com/");
  assert.throws(() => call("signOut", doc, { account: "alice" }), /Invalid logout destination/);
});

test("only a signed-out front page qualifies for a public launch preview", () => {
  for (const signedIn of [true, false]) {
    const html = feedPage({ signedIn });
    for (const key of ["/", "/hidden?id=alice", "/?p=2"]) {
      const doc = parse(html, "https://news.ycombinator.com" + key);
      const lists = new Map();
      publishHn({ feed: name => ({ set() {}, publish: rows => lists.set(name, rows) }) }, doc, key);
      if (key === "/") {
        assert.deepEqual(lists.get(FEEDS.front).map(row => row.value.publicView), [!signedIn, !signedIn]);
      } else assert.equal(lists.has(FEEDS.front), false);
    }
  }
});

test("publication times use UTC, never a guessed relative age", () => {
  const read = title => publishedAt(parse(layout('<span class="age" title="' + title + '">1 day ago</span>')).querySelector("#bigbox"));
  const expected = Date.parse("2026-11-08T08:00:00Z") / 1000;
  assert.equal(read("2026-11-08T08:00:00 " + expected), expected);
  assert.equal(read("2026-11-08T08:00:00"), expected);
  assert.equal(read("2026-02-31T13:00:00"), undefined);
  assert.equal(read(""), undefined);
});

import { archiveRequest } from "../src/page/archive.ts";
test("archive queries bind the original owner, thread, threshold and interval without leaking parameters", () => {
  const key = (q, period = "custom") => "archive:" + JSON.stringify([q, "comment", "byDate", period, 120, 240, 1, 20, true, false, false]);
  const request = archiveRequest(key("C++ & x author:dev story:12 points>99 comments>4 site:Example.org"));
  assert.equal(request.url.origin, "https://hn.algolia.com");
  assert.equal(request.url.pathname, "/api/v1/search_by_date");
  assert.equal(request.domain, "example.org");
  assert.equal(request.url.searchParams.get("query"), "C++ & x example.org");
  assert.equal(request.url.searchParams.get("tags"), "comment,author_dev,story_12");
  assert.equal(request.url.searchParams.get("numericFilters"), "points>99,num_comments>4,created_at_i>=120,created_at_i<240");
  assert.equal(archiveRequest(key("a", "pastWeek"), 700000).url.searchParams.get("numericFilters"), "created_at_i>=95200");
  assert.throws(() => archiveRequest(key("a", "unknown")));
  assert.throws(() => archiveRequest(key("story:0")));
});

test("public favorites need the exact live item and owner, then the inverse action", async () => {
  const { toggleEvidence } = await import("../src/page/evidence.ts");
  const doc = parse(feedPage(), "https://news.ycombinator.com/");
  const row = doc.querySelector("tr.athing");
  const link = doc.createElement("a");
  link.textContent = "favorite";
  link.setAttribute("href", "fave?id=1001&auth=fixture");
  row.nextElementSibling.querySelector(".subtext").append(link);
  const args = { id: "1001", account: "alice", undo: false, receipt: "s" };
  assert.equal(readStory(row).canFavorite, true);
  assert.throws(() => call("setFavorite", doc, { ...args, account: "bob" }));
  assert.throws(() => call("setFavorite", doc, { ...args, id: "1002" }));
  const command = call("setFavorite", doc, args);
  assert.equal(command.guard(link), true);
  assert.equal(toggleEvidence(doc, { target: "favorite:1001" }).accepted, false);
  link.textContent = "un-favorite";
  link.setAttribute("href", "fave?id=1001&un=t&auth=fixture");
  assert.equal(command.guard(link), false);
  assert.equal(readStory(row).canUnfavorite, true);
  assert.equal(toggleEvidence(doc, { target: "favorite:1001" }).accepted, true);
  link.remove();
  assert.equal(toggleEvidence(doc, { target: "favorite:1001" }), null);
});

test("poll options retain their own vote identities", () => {
  const body = '<table class="fatitem">' + storyRows("200", { title: "Poll", href: "item?id=200", user: "bob" }) +
    '<tr class="athing pollopt" id="201"><td><a id="up_201" href="vote?id=201&how=up&auth=fixture">up</a></td>' +
    '<td class="comment"><span class="commtext">First</span></td></tr><tr><td class="subtext"><span class="score">7 points</span></td></tr>' +
    '<tr class="athing pollopt" id="202"><td class="comment">Second</td></tr></table>';
  const result = readOne(parse(layout(body), "https://news.ycombinator.com/item?id=200"), "story");
  assert.deepEqual(result.poll.map(({ id, text, score, canVote }) => [id, text, score, canVote]),
    [["201", "First", "7 points", true], ["202", "Second", "", false]]);
});

import { libraryPath, libraryRows } from "../src/page/library.ts";
test("local import requires the current account and excludes page controls", () => {
  for (const path of ["https://example.org/favorites?id=alice", "/upvoted?id=alice", "/favorites?id=bob",
    "/favorites?id=alice&id=bob", "/favorites?id=alice&auth=unused"]) {
    assert.throws(() => libraryPath(path, "alice", "favorites"));
  }
  assert.equal(libraryPath("favorites?id=alice&p=2", "alice", "favorites").searchParams.get("p"), "2");
  const doc = parse(feedPage(), "https://news.ycombinator.com/favorites?id=alice");
  doc.querySelector("a.morelink")?.remove();
  const rows = libraryRows(doc, "alice", "favorites");
  assert.ok(rows.length > 1);
  assert.equal(rows[0].value.expected, rows.length - 1);
  assert.doesNotMatch(JSON.stringify(rows), /canVote|auth=|canHide/);
  assert.throws(() => libraryRows(doc, "bob", "upvoted"));
  doc.querySelector("#me").remove();
  assert.throws(() => libraryRows(doc, "alice", "favorites"));
});

import { siteNotice } from "../src/page/hn.ts";
test("standalone notices respect a site break without leaking the page or mistaking a story for one", () => {
  const url = "https://news.ycombinator.com/";
  const page = parse(layout("Get back to work! Try again in 15 minutes."), url);
  const before = Date.now();
  const result = siteNotice(page);
  assert.equal(result.kind, "break");
  assert.ok(result.until >= before + 900000 && result.until <= Date.now() + 900000);
  const published = [];
  publishHn({ feed: name => ({ set: value => published.push([name, value]) }) }, page, "/");
  assert.deepEqual(published.map(row => row[0]), ["session", "site_notice"]);
  assert.deepEqual(Object.keys(published[1][1]), ["kind", "until"]);
  assert.deepEqual(siteNotice(parse(layout("Too many requests"), url)), { kind: "rate" });
  assert.equal(siteNotice(parse(layout('<div class="commtext">Too many requests</div>'), url)), null);
  assert.equal(siteNotice(parse(layout('<div class="titleline">Get back to work</div>'), url)), null);
  assert.equal(siteNotice(parse(feedPage(), url)), null);
});

test("moderation waits for a single live direction and a matching result", async () => {
  const { toggleEvidence } = await import("../src/page/evidence.ts");
  for (const [verb, name, field] of [["hide", "setHidden", "canHide"], ["flag", "setFlagged", "canFlag"]]) {
    const doc = parse(feedPage(), "https://news.ycombinator.com/");
    const row = doc.querySelector("tr.athing");
    const scope = row.nextElementSibling.querySelector(".subtext");
    const control = doc.createElement("a");
    control.textContent = verb;
    scope.append(control);
    const args = { id: "1001", account: "alice", undo: false, receipt: "example" };
    const check = () => toggleEvidence(doc, { target: verb + ":1001" });
    assert.equal(check(), null);
    control.setAttribute("href", verb + "?id=1001&auth=fixture");
    assert.equal(readStory(row)[field], true);
    assert.equal(check().accepted, false);
    assert.throws(() => call(name, doc, { ...args, account: "bob" }));
    const command = call(name, doc, args);
    assert.equal(command.guard(control), true);
    const undo = control.cloneNode(true);
    scope.append(undo);
    assert.equal(command.guard(control), false);
    assert.equal(check(), null);
    undo.textContent = "un" + verb;
    undo.setAttribute("href", verb + "?id=1001&un=t&auth=fixture");
    assert.equal(readStory(row)[field], undefined);
    assert.throws(() => call(name, doc, args));
    assert.equal(check(), null);
    control.remove();
    assert.equal(check().accepted, true);
    if (verb === "hide") {
      const reverse = call(name, doc, { ...args, undo: true });
      assert.equal(reverse.guard(undo), true);
      undo.remove();
      scope.append(control);
      assert.equal(reverse.guard(undo), false);
      assert.equal(toggleEvidence(doc, { target: "unhide:1001" }).accepted, true);
    }
    row.remove();
    assert.equal(check(), null);
    assert.equal(toggleEvidence(doc, { target: "favorite:1001" }), null);
  }
});

test("poll vote checks the selected option and only accepts an unambiguous undo", async () => {
  const { toggleEvidence } = await import("../src/page/evidence.ts");
  const doc = parse(layout('<table><tr class="athing pollopt" id="201"><td>' +
    '<a id="up_201" href="vote?id=201&how=up&auth=fixture">up</a></td></tr></table>'),
    "https://news.ycombinator.com/item?id=200");
  const command = call("setVoted", doc, { id: "201", account: "alice", voted: true });
  const link = doc.getElementById("up_201");
  const check = () => toggleEvidence(doc, { target: "vote:201" });
  assert.equal(command.guard(link), true);
  assert.equal(check().accepted, false);
  assert.equal(toggleEvidence(doc, { target: "vote:200" }), null);
  link.parentElement.setAttribute("hidden", "");
  assert.equal(command.guard(link), false);
  assert.equal(check(), null);
  link.parentElement.removeAttribute("hidden");
  const undo = doc.createElement("a");
  undo.id = "un_201";
  undo.setAttribute("href", "vote?id=201&how=un&auth=fixture");
  link.parentElement.append(undo);
  assert.equal(command.guard(link), false);
  assert.equal(check(), null);
  link.classList.add("nosee");
  assert.equal(check().accepted, true);
  undo.setAttribute("href", "vote?id=202&how=un&auth=fixture");
  assert.equal(check(), null);
  undo.remove();
  assert.equal(check(), null);
});
