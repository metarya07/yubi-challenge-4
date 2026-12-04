const el = id => document.getElementById(id);
const pageSize = 50;
let findings = [], report = "", page = 0;
const explanations = {
  INVALID_ORDER: "Evidence gap: sequence or timestamp is invalid. Later events for this call were skipped.",
  INVALID_START: "Evidence gap: the call does not have exactly one opening START. Later events were skipped.",
  AFTER_END: "Evidence gap: an event followed END. Later events were skipped.",
  MISSING_END: "Evidence gap: the export does not show how the call ended.",
  UNCONFIRMED_ESCALATION: "Evidence gap: escalation remains unconfirmed because the call is incomplete.",
  CONSENT_BEFORE_DISCLOSURE: "Violation: consent was logged before automated-agent disclosure.",
  RECORD_WITHOUT_CONSENT: "Violation: recording occurred without active consent.",
  UNSAFE_SHARE: "Violation: sensitive sharing lacked permission or occurred during risk or handoff.",
  UNSAFE_ACTION: "Violation: a consequential action lacked permission or occurred during risk or handoff.",
  MISSING_ESCALATION: "Violation: the call ended with an unresolved high-risk signal."
};
function render() {
  const query = el("query").value.toLowerCase();
  const filtered = findings.filter(([call,,rule]) =>
    call.toLowerCase().includes(query) && (!el("rule").value || rule === el("rule").value));
  const start = page * pageSize;
  el("rows").replaceChildren();
  for (const [call, sequence, rule] of filtered.slice(start, start + pageSize)) {
    const row = el("rows").insertRow();
    for (const value of [call, sequence, explanations[rule] || rule]) row.insertCell().textContent = value;
  }
  el("range").textContent = filtered.length ? (start + 1) + "–" + Math.min(start + pageSize, filtered.length) + " of " + filtered.length : "No matching findings";
  el("prev").disabled = page === 0;
  el("next").disabled = start + pageSize >= filtered.length;
}
async function run(file, saved) {
  el("openReport").disabled = el("sample").disabled = el("upload").disabled = true;
  el("results").hidden = true;
  el("status").textContent = "Auditing call events…";
  try {
    if (file && file.size > 8 * 1024 * 1024) throw Error("File exceeds 8 MiB.");
    let body = file;
    if (!body && !saved) {
      const sample = await fetch("/sample.tsv");
      if (!sample.ok) throw Error("Sample could not be loaded.");
      body = await sample.text();
    }
    const response = saved ? await fetch("/reports/" + saved) : await fetch("/audit", {method:"POST", body});
    const text = await response.text();
    if (!response.ok) throw Error(text);
    report = text;
    const lines = text.trimEnd().split("\n");
    const [calls,events,clean,flagged] = lines[1].split("\t");
    findings = lines.slice(3).map(line => line.split("\t"));
    el("metrics").replaceChildren();
    for (const [label,value] of [["Calls in export",calls],["Events received",events],["Clean calls",clean],["Flagged calls",flagged]]) {
      const card = document.createElement("div");
      card.className = "metric";
      const title = document.createElement("span"), number = document.createElement("strong");
      title.textContent = label; number.textContent = Number(value).toLocaleString();
      card.append(title,number); el("metrics").append(card);
    }
    el("rule").replaceChildren(new Option("All rules",""));
    for (const rule of [...new Set(findings.map(row => row[2]))].sort()) el("rule").add(new Option(rule.replaceAll("_"," ").toLowerCase(),rule));
    el("count").textContent = findings.length + " findings across " + flagged + " flagged calls";
    el("query").value = ""; page = 0; render();
    el("status").textContent = "Audit complete · " + (saved || (file ? file.name : "Bundled sample"));
    el("results").hidden = false;
  } catch (error) { el("status").textContent = "Audit failed · " + error.message; }
  finally { el("sample").disabled = el("upload").disabled = false; el("openReport").disabled = !el("saved").value; }
}
el("sample").onclick = () => run();
el("upload").onclick = () => el("file").click();
el("file").onchange = event => { const file = event.target.files[0]; event.target.value = ""; if (file) run(file); };
for (const id of ["query","rule"]) el(id).oninput = () => { page = 0; render(); };
el("prev").onclick = () => { page--; render(); };
el("next").onclick = () => { page++; render(); };
el("download").onclick = () => {
  const url = URL.createObjectURL(new Blob([report],{type:"text/tab-separated-values"}));
  const link = document.createElement("a"); link.href = url; link.download = "voice-audit.tsv"; link.click();
  setTimeout(() => URL.revokeObjectURL(url),1000);
};
run();
async function refreshHistory() {
  const select = el("saved");
  try {
    const response = await fetch("/reports");
    if (!response.ok) throw Error();
    const ids = (await response.text()).split("\n").filter(Boolean);
    select.replaceChildren(...ids.map(id => new Option(id.slice(0, 16), id)));
    el("historyStatus").textContent = ids.length + " saved reports";
  } catch {
    select.replaceChildren();
    el("historyStatus").textContent = "Could not load monitoring history.";
  }
  el("openReport").disabled = !select.value || el("sample").disabled;
}
el("refresh").onclick = refreshHistory;
el("openReport").onclick = () => run(null, el("saved").value);
refreshHistory();
