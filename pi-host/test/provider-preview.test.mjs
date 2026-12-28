import test from "node:test";
import assert from "node:assert/strict";
import { createModels, InMemoryCredentialStore } from "@earendil-works/pi-ai";
import { ProviderRegistry } from "../src/providers.ts";
import { SessionManager } from "../src/sessions.ts";

const profile = (id, priorityRequested, api = "openai-responses") => ({
  id, name: id, baseUrl: "https://example.invalid/v1", images: false,
  models: [{ id: "test-model", images: false, reasoning: true, efforts: ["low","high"],
    contextWindow: 96000, api, priorityRequested }],
});

test("priority is isolated by provider and protocol, reset on removal", async () => {
  const credentials = new InMemoryCredentialStore();
  const registry = new ProviderRegistry(createModels({credentials}), credentials);
  await registry.syncCustomProviders([profile("one",true),profile("two",false),
    profile("three",true,"openai-completions"),profile("four",true,"anthropic-messages")],{});
  assert.equal(registry.requestsPriority("one","test-model"),true);
  for (const id of ["two","three","four","openai-codex"]) assert.equal(registry.requestsPriority(id,"test-model"),false);
  await registry.syncCustomProviders([],{});
  assert.equal(registry.requestsPriority("one","test-model"),false);
});

test("actual Responses request body at the fetch boundary, no remote connection", async () => {
  const credentials = new InMemoryCredentialStore();
  const models = createModels({credentials});
  const registry = new ProviderRegistry(models,credentials);
  const manager = new SessionManager(models,undefined,(p,m)=>registry.requestsPriority(p,m));
  const calls = [];
  const originalFetch = globalThis.fetch;
  const events = [];
  globalThis.ZaiBridge = {postMessage: raw => events.push(JSON.parse(raw))};
  globalThis.fetch = async (input, init) => {
    const req = new Request(input,init);
    assert.equal(req.url,"https://example.invalid/v1/responses");
    calls.push(await req.json());
    const response = {id:"test",object:"response",status:"completed",created_at:1,
      model:"test-model",output:[],usage:{input_tokens:2,output_tokens:1,total_tokens:3}};
    const message = "event: response.completed\ndata: " +
      JSON.stringify({type:"response.completed", response,sequence_number:1}) + "\n\n";
    return new Response(message,{headers:{"Content-Type":"text/event-stream"}});
  };
  try {
    for (const flag of [false,true,false]) {
      await registry.syncCustomProviders([profile("channel",flag)],{channel:"local-test-only"});
      await manager.configure({session:"case",modelId:"test-model",provider:"channel",messages:[],
        systemPrompt:"test", toolSpecs:[], thinkingLevel:"low",compaction:{mode:"off"}});
      await manager.runPrompt("case","test");
    }
    assert.equal(calls.length,3,JSON.stringify(events.filter(e=>e.type==="error"||e.type==="assistant_end").slice(-1)));
    assert.deepEqual(calls.map(p=>p.service_tier),[undefined,"priority",undefined]);
    assert.deepEqual(calls.map(p=>p.reasoning?.effort),["low","low","low"]);
    assert.equal(calls[1].store,false);
    assert.equal(events.filter(e=>e.type==="assistant_end" && e.stopReason==="error").length,0);
  } finally {
    manager.dispose("case");
    globalThis.fetch=originalFetch;
    delete globalThis.ZaiBridge;
  }
});

test("removing a saved key clears the active Pi credential too", async () => {
  const credentials = new InMemoryCredentialStore();
  const registry = new ProviderRegistry(createModels({credentials}), credentials);
  const channels = [profile("custom_demo", false)];
  await registry.syncCustomProviders(channels, { custom_demo: "demo-value" });
  assert.equal((await credentials.list()).some(c => c.providerId === "custom_demo"), true);
  await registry.syncCustomProviders(channels, {});
  assert.equal((await credentials.list()).some(c => c.providerId === "custom_demo"), false);
});
