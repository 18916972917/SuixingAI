// node --experimental-transform-types --test test/task-progress.test.mjs
import test from "node:test";
import assert from "node:assert/strict";
import { TaskProgress, navigationParameters, nativeArgs } from "../src/task-progress.ts";
import { pruneOldScreens, savableTranscript, SCREEN_NOW } from "../src/phone-tools.ts";
import { SessionManager } from "../src/sessions.ts";
import { settle } from "../src/bridge.ts";

const t = text => ({ type: "text", text });
const img = data => ({ type: "image", data, mimeType: "image/jpeg" });
const user = text => ({ role: "user", content: [t(text)] });
const tool = (toolName, ...content) => ({ role: "toolResult", toolName, content });
const screen = (label, pkg) => "app: " + label + " (" + pkg + ")\nscreen: 720x1280 via accessibility\n";
const study = screen("学习通", "com.chaoxing.mobile");
const map = screen("百度地图", "com.baidu.BaiduMap");
const note = "学习通：明天的课改到上午九点";
const images = messages => messages.flatMap(m => m.content.filter(c => c.type === "image").map(c => c.data));
const texts = messages => messages.flatMap(m => m.content.filter(c => c.type === "text").map(c => c.text));

test("runtime keeps 8 screens / 3 screenshots; saved transcript still 2 / 0", async () => {
  const input = [user("go"), ...Array.from({ length: 11 }, (_, i) =>
    tool("tap", t("tap" + i + SCREEN_NOW + "display-" + i), img(i)))];
  const out = await pruneOldScreens(input);
  assert.deepEqual(images(out), [8, 9, 10]);
  assert.equal(texts(out).filter(s => s.includes("display-")).length, 8);
  assert.ok(texts(out).includes("tap2\n[older screen snapshot omitted]"));
  assert.ok(texts(out).includes("tap3" + SCREEN_NOW + "display-3"));
  const saved = savableTranscript(input);
  assert.equal(texts(saved).filter(s => s.includes("display-")).length, 2);
  assert.deepEqual(images(saved), []);
  assert.equal(images(input).length, 11);
});

test("new question drops previous screenshots, old layout and user image", async () => {
  const old = { role: "user", content: [t("old question"), img("private")] };
  const out = await pruneOldScreens([old, tool("read_screen", t("previous layout"), img("old")),
    user("new question"), tool("screenshot", t("new layout"), img("new"))]);
  assert.deepEqual(images(out), ["new"]);
  assert.ok(!texts(out).includes("previous layout"));
  assert.ok(texts(out).includes("old question"));
});

test("image window does not expand for private files or unrelated tools", async () => {
  const out = await pruneOldScreens([user("go"), tool("phone_view_file", img("private")),
    tool("screenshot", img("screen1")), tool("read_screen", img("screen2"))]);
  assert.deepEqual(images(out), ["screen1", "screen2"]);
});

test("marks verified facts, skips completed target even via package name, permits a specific refresh", () => {
  const p = new TaskProgress();
  p.observe("study", {}, "已打开");
  p.observe("tap", {}, "点开通知" + SCREEN_NOW + study);
  assert.equal(p.before("transit", { completed: note }), undefined);
  p.observe("transit", {}, "ok");
  const open = { app_name: "com.chaoxing.mobile" };
  assert.match(p.before("open_app", open), /已.*完成/);
  assert.match(p.before("study", { revisit_reason: "再次确认" }), /未切换/);
  const refresh = { ...open, revisit_reason: "用户要求查同一课程的截止日期" };
  assert.equal(p.before("open_app", refresh), undefined);
  p.observe("open_app", refresh, "打开" + SCREEN_NOW + study);
  p.observe("read_screen", {}, map);
  assert.match(p.before("open_app", refresh), /未切换/);
});

test("without a checkpoint A B A is permitted, A B A B is stopped, no fabricated result", () => {
  const p = new TaskProgress();
  p.observe("open_app", { app_name: "学习通" }, "打开" + SCREEN_NOW + study);
  p.observe("transit", {}, "ok");
  assert.equal(p.before("study", {}), undefined);
  p.observe("study", {}, "ok");
  assert.match(p.before("open_uri", { uri: "baidumap://map/route" }), /反复切换/);
  assert.equal(p.before("transit", { revisit_reason: "距上次查询已过15分钟，刷新实时到站时间" }), undefined);
  assert.equal(p.before("wechat", {}), undefined);
  assert.doesNotMatch(texts(p.context([tool("read_screen", t(study))])).join(""), /已完成/);
});

test("checkpoints survive loss of old frames without modifying, duplicating, or leaking transcript", () => {
  const p = new TaskProgress();
  p.observe("screenshot", {}, study);
  p.before("open_app", { app_name: "百度地图", completed: note });
  p.observe("open_app", { app_name: "百度地图" }, "打开" + SCREEN_NOW + map);
  const original = [tool("screenshot", t(map), img(1))];
  for (let i = 0; i < 18; i++) {
    const view = p.context(original);
    assert.equal(texts(view).filter(s => s.includes(note)).length, 1);
    assert.equal(texts(original).length, 1);
  }
  assert.deepEqual(new TaskProgress().context(original), original);
  p.reset();
  assert.deepEqual(p.context(original), original);
  assert.equal(p.before("study", {}), undefined);
});

test("fields are optional and never passed into Android; generic tools unchanged", () => {
  const schema = { type: "object", properties: { app_name: { type: "string" } }, required: ["app_name"] };
  const extra = navigationParameters("open_app", schema);
  assert.ok(extra.properties.completed && extra.properties.revisit_reason);
  assert.deepEqual(extra.required, ["app_name"]);
  assert.equal(navigationParameters("phone_edit_file", schema), schema);
  const args = { app_name: "测试", completed: note, revisit_reason: "复查" };
  assert.deepEqual(nativeArgs("open_app", args), { app_name: "测试" });
  assert.equal(nativeArgs("mcp_some_tool", args), args);
});

test("non-screen data cannot set the current app, only prior confirmed app is remembered", () => {
  const p = new TaskProgress();
  p.observe("study", {}, "ok");
  p.observe("phone_read_file", {}, "file" + SCREEN_NOW + map);
  p.before("transit", { completed: note });
  p.observe("transit", {}, "ok");
  assert.match(p.before("study", {}), /未切换/);
});

test("real Pi agent loop with scripted model and Android bridge, including blocked launch and next prompt", async () => {
  const model = { api: "openai-responses", id: "fake", name: "fake", provider: "local",
    input: ["text", "image"], reasoning: false, contextWindow: 128000, maxTokens: 4096,
    cost: { input: 0, output: 0, cacheRead: 0, cacheWrite: 0 } };
  const plan = [
    ["study", {}], ["open_app", { app_name: "百度地图", completed: note }],
    ["study", {}], null, ["study", {}], null,
  ];
  const requests = [], sent = [], checked = [], events = [];
  const models = {
    getModel: () => model,
    streamSimple(_model, ctx) {
      requests.push(structuredClone(ctx.messages));
      const next = plan.shift();
      const msg = { role: "assistant", api: model.api, model: model.id, provider: model.provider,
        timestamp: Date.now(), usage: { input: 500, output: 10, totalTokens: 510, cacheRead: 0, cacheWrite: 0 },
        content: next ? [{ type: "toolCall", name: next[0], arguments: next[1], id: "call_" + requests.length }] : [t("完成")],
        stopReason: next ? "toolUse" : "stop" };
      return { result: async () => msg, async *[Symbol.asyncIterator]() { yield { type: "done", message: msg }; } };
    },
  };
  globalThis.ZaiBridge = { postMessage(raw) {
    const ev = JSON.parse(raw);
    events.push(ev);
    if (ev.type === "before_tool") {
      checked.push(ev.args);
      settle(ev.id, true, {});
    } else if (ev.type === "tool") {
      sent.push([ev.name, ev.args]);
      settle(ev.id, true, { text: "启动" + SCREEN_NOW + (ev.name === "study" ? study : map) });
    }
  }};
  const manager = new SessionManager(models);
  try {
    const tools = ["study", "open_app"].map(name => ({ name, label: name, description: name,
      parameters: { type: "object", properties: name === "study" ? {} : {app_name: {type: "string"}} } }));
    await manager.configure({ session: "s", provider: model.provider, modelId: model.id,
      systemPrompt: "test", toolSpecs: tools, compaction: { mode: "off" } });
    await manager.runPrompt("s", "查通知和公交");
    assert.deepEqual(sent, [["study", {}], ["open_app", { app_name: "百度地图" }]]);
    assert.deepEqual(checked, [{}, { app_name: "百度地图" }, {}]);
    assert.ok(events.filter(e => e.type === "tool_start").every(e => !("completed" in e.args)));
    assert.match(JSON.stringify(requests[2].at(-1)), /上午九点/);
    assert.match(JSON.stringify(requests[3].at(-1)), /未切换/);
    assert.equal(events.filter(e => e.type === "idle").length, 1);
    assert.ok(!events.some(e => e.type === "transcript" && JSON.stringify(e.messages).includes("本轮进度")));
    await manager.runPrompt("s", "重新查学习通");
    assert.equal(sent.length, 3);
    assert.equal(sent[2][0], "study");
    assert.doesNotMatch(JSON.stringify(requests.at(-1)), /本轮进度/);
    assert.equal(plan.length, 0);
  } finally {
    manager.dispose("s");
    delete globalThis.ZaiBridge;
  }
});
