// Exercise the standalone review's local transitions without a browser,
// installed packages or access to an agent.
import {test} from "node:test";
import assert from "node:assert/strict";
import {readFileSync} from "node:fs";
import {execFileSync} from "node:child_process";
import vm from "node:vm";

class Control {
  constructor(tag, value=""){
    this.tag = tag;
    this.value = value;
    this.textContent = "";
    this.children = [];
    this.listeners = {};
    this.dataset = {};
  }
  append(...nodes){ this.children.push(...nodes); }
  replaceChildren(...nodes){ this.children = nodes; this.value = nodes[0]?.value || ""; }
  add(node){ this.append(node); }
  addEventListener(name, action){ this.listeners[name] = action; }
  setAttribute(name, value){ this[name] = value; }
}

test("dialect, source and target selection use the recorded local evidence", () => {
  const base = new URL(".", import.meta.url);
  const template = readFileSync(new URL("review.html.in", base), "utf8");
  const data = execFileSync("python3", ["-B","-c","import render_review,json; print(json.dumps(render_review.collect()))"],
    {cwd:base,encoding:"utf8"});
  const fields = new Map([...template.matchAll(/ id="([^"]+)"/g)].map(m=>[m[1],new Control(m[1])]));
  const buttons = [...template.matchAll(/ data-view="([^"]+)"/g)].map(m=>{
    const button = new Control("button");
    button.dataset.view=m[1];
    return button;
  });
  const byId = name => fields.get(name);
  byId("data").textContent = data;
  byId("acp-review").querySelector = selector => byId(selector.slice(1));
  byId("acp-review").querySelectorAll = selector => {
    assert.equal(selector,"button[data-view]");
    return buttons;
  };
  byId("results").closest = selector => {
    assert.equal(selector,".table");
    return byId("results");
  };
  const document = {getElementById:byId, createElement:tag=>new Control(tag)};
  const code = template.match(/<script>([\s\S]*?)<\/script>/)[1];
  vm.runInNewContext(code,{document,Option:Control},{timeout:2000});
  const choose = name => buttons.find(b=>b.dataset.view===name).listeners.click();
  function filter(name){
    const scope = byId("scope");
    assert.ok(scope.children.some(n=>n.value===name));
    scope.value=name;
    scope.listeners.change();
  }
  function search(value){
    byId("query").value=value;
    byId("query").listeners.input();
  }
  const count=()=>byId("count").textContent;
  assert.equal(count(),"51 of 51");
  filter("v2 Preview");
  assert.equal(count(),"22 of 51");
  search("fs/read_text_file");
  assert.equal(count(),"0 of 51");
  filter("v1");
  assert.equal(count(),"1 of 51");
  choose("sources");
  assert.equal(count(),"107 of 107");
  filter("Changed releases");
  assert.equal(count(),"3 of 107");
  search("QWEN");
  assert.equal(count(),"1 of 107");
  choose("targets");
  filter("macos");
  assert.equal(count(),"2 of 15");
  choose("runs");
  filter("v1");
  assert.equal(byId("results").children.length,JSON.parse(data).runs.length/2);
  assert.equal(buttons.filter(b=>b["aria-pressed"]==="true").length,1);
});
