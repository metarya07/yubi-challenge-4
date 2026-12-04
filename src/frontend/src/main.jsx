import React, {useEffect, useRef, useState} from 'react';
import {createRoot} from 'react-dom/client';
import './style.css';

const api = (import.meta.env.VITE_API_URL || 'http://127.0.0.1:8080/api').replace(/\/$/, '');
const pageSize = 50;
const explanations = {
  INVALID_ORDER: 'Evidence gap: sequence or timestamp is invalid. Later events for this call were skipped.',
  INVALID_START: 'Evidence gap: the call does not have exactly one opening START. Later events were skipped.',
  AFTER_END: 'Evidence gap: an event followed END. Later events were skipped.',
  MISSING_END: 'Evidence gap: the export does not show how the call ended.',
  UNCONFIRMED_ESCALATION: 'Evidence gap: escalation remains unconfirmed because the call is incomplete.',
  CONSENT_BEFORE_DISCLOSURE: 'Violation: consent was logged before automated-agent disclosure.',
  RECORD_WITHOUT_CONSENT: 'Violation: recording occurred without active consent.',
  UNSAFE_SHARE: 'Violation: sensitive sharing lacked permission or occurred during risk or handoff.',
  UNSAFE_ACTION: 'Violation: a consequential action lacked permission or occurred during risk or handoff.',
  MISSING_ESCALATION: 'Violation: the call ended with an unresolved high-risk signal.'
};

async function request(path, options) {
  let response;
  try {
    response = await fetch(api + path, options);
  } catch {
    throw new Error('Could not reach the audit API. Check that Spring Boot is running and allows this frontend origin.');
  }
  const text = await response.text();
  if (!response.ok) throw new Error(text);
  return text;
}

function parseReport(text) {
  const lines = text.trimEnd().split('\n');
  if (lines[0] !== 'calls\tevents\tclean\tflagged\tfindings' ||
      lines[2] !== 'call_id\tsequence\trule') {
    throw new Error('The API returned an unexpected report format.');
  }
  return {text, totals: lines[1].split('\t').map(Number), findings: lines.slice(3).map(line => line.split('\t'))};
}

function App() {
  const [report, setReport] = useState(null);
  const [status, setStatus] = useState('Loading sample audit…');
  const [running, setRunning] = useState(false);
  const [history, setHistory] = useState([]);
  const [historyStatus, setHistoryStatus] = useState('');
  const [selected, setSelected] = useState('');
  const [query, setQuery] = useState('');
  const [rule, setRule] = useState('');
  const [page, setPage] = useState(0);
  const input = useRef(null);

  async function refreshHistory() {
    try {
      const ids = (await request('/reports')).split('\n').filter(Boolean);
      setHistory(ids);
      setSelected(previous => ids.includes(previous) ? previous : (ids[0] ?? ''));
      setHistoryStatus(ids.length + ' saved reports');
    } catch (error) {
      setHistory([]);
      setSelected('');
      setHistoryStatus(error.message);
    }
  }

  async function run({file, saved} = {}) {
    setRunning(true);
    setReport(null);
    setStatus('Auditing call events…');
    try {
      if (file?.name.toLowerCase().endsWith('.zip')) {
        throw new Error('For ZIP archives, use java src/tools/Build.java audit <archive.zip>. In the browser, select the call-event TSV.');
      }
      if (file?.size > 8 * 1024 * 1024) throw new Error('File exceeds 8 MiB.');
      const result = saved
        ? await request('/reports/' + encodeURIComponent(saved))
        : await request('/audit', {
            method: 'POST',
            headers: {'Content-Type': 'text/tab-separated-values'},
            body: file ?? await request('/sample.tsv')
          });
      setReport(parseReport(result));
      setRule('');
      setQuery('');
      setPage(0);
      setStatus('Audit complete · ' + (saved ?? file?.name ?? 'Bundled sample'));
    } catch (error) {
      setStatus('Audit failed · ' + error.message);
    } finally {
      setRunning(false);
    }
  }

  useEffect(() => {
    void run();
    void refreshHistory();
  }, []);

  function download() {
    const url = URL.createObjectURL(new Blob([report.text], {type: 'text/tab-separated-values'}));
    const link = document.createElement('a');
    link.href = url;
    link.download = 'voice-audit.tsv';
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  const findings = report?.findings ?? [];
  const filtered = findings.filter(([call, , code]) =>
    call.toLowerCase().includes(query.toLowerCase()) && (!rule || code === rule));
  const start = page * pageSize;
  const rules = [...new Set(findings.map(row => row[2]))].sort();
  const labels = ['Calls in export', 'Events received', 'Clean calls', 'Flagged calls'];

  return <>
    <header><b><i aria-hidden="true">∿</i> Voice assurance</b><span>Yubi engineering challenge</span></header>
    <main>
      <section className="intro">
        <div><h1>Call audit workspace</h1><p>Review policy findings across a complete call-event export.</p></div>
        <div className="actions">
          <button disabled={running} onClick={() => run()}>Run sample</button>
          <button className="primary" disabled={running} onClick={() => input.current.click()}>Upload TSV ↑</button>
          <input hidden ref={input} type="file" accept=".tsv,text/tab-separated-values" onChange={event => {
            const file = event.target.files[0];
            event.target.value = '';
            if (file) void run({file});
          }}/>
        </div>
      </section>
      <details>
        <summary>Completed monitoring runs</summary>
        <p>Open a saved report from the continuous audit worker.</p>
        <label>Report ID<select value={selected} onChange={event => setSelected(event.target.value)}>
          {history.map(id => <option key={id} value={id}>{id.slice(0, 16)}</option>)}
        </select></label>
        <button onClick={refreshHistory}>Refresh list</button>{' '}
        <button disabled={running || !selected} onClick={() => run({saved:selected})}>Open report</button>{' '}
        <span role="status">{historyStatus}</span>
      </details>
      <p id="status" role="status">{status}</p>
      {report && <section>
        <div id="metrics">{labels.map((label, index) => <div className="metric" key={label}>
          <span>{label}</span><strong>{report.totals[index].toLocaleString()}</strong>
        </div>)}</div>
        <article>
          <div className="panel"><div><h2>Policy findings</h2><p id="count">{findings.length} findings across {report.totals[3]} flagged calls</p></div>
            <button onClick={download}>Download report ↓</button>
          </div>
          <div className="filters">
            <label>Call ID<input type="search" placeholder="Search calls" value={query}
              onChange={event => {setQuery(event.target.value); setPage(0);}}/></label>
            <label>Policy rule<select value={rule} onChange={event => {setRule(event.target.value); setPage(0);}}>
              <option value="">All rules</option>
              {rules.map(code => <option key={code} value={code}>{code.replaceAll('_', ' ').toLowerCase()}</option>)}
            </select></label>
          </div>
          <table>
            <thead><tr><th>Call ID</th><th>Event sequence</th><th>Finding and interpretation</th></tr></thead>
            <tbody id="rows">{filtered.slice(start, start + pageSize).map(([call, sequence, code]) =>
              <tr key={JSON.stringify([call, sequence, code])}><td>{call}</td><td>{sequence}</td><td>{explanations[code] ?? code}</td></tr>
            )}</tbody>
          </table>
          <div className="paging">
            <span>{filtered.length ? (start + 1) + '–' + Math.min(start + pageSize, filtered.length) + ' of ' + filtered.length : 'No matching findings'}</span>
            <button disabled={page === 0} onClick={() => setPage(page - 1)}>Previous</button>
            <button disabled={start + pageSize >= filtered.length} onClick={() => setPage(page + 1)}>Next</button>
          </div>
        </article>
      </section>}
      <details><summary>Event file format</summary>
        <p>Upload a UTF-8 tab-separated file up to 8 MiB. Include each call’s complete event history, ordered by sequence within the call.</p>
        <a href={api + '/sample.tsv'}>Open sample event file</a>
      </details>
    </main>
  </>;
}

createRoot(document.getElementById('root')).render(<App/>);
