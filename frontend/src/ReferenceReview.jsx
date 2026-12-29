import React, {useState} from 'react';
import {AlertTriangle, CheckCircle, Download} from 'lucide-react';
import {planReferences, validateCopy} from './hdiReferences.js';
import {downloadWorkspace} from './massaWorkspace.js';
import './referenceReview.css';

function suggested(pair) {
    return Object.fromEntries(pair.refs.map(ref => [ref.key, ref.suggested]));
}

function masked(value) {
    return value ? '••••' + (value.length > 4 ? value.slice(-4) : '') : 'Ausente';
}

export default function ReferenceReview({workspace, pairs, onKeep, onCancel, onExport, busy}) {
    const [selection, setSelection] = useState(0);
    const pair = pairs[selection];
    const [values, setValues] = useState(() => suggested(pair));
    const [step, setStep] = useState('inspect');
    const [changes, setChanges] = useState([]);
    const [error, setError] = useState('');
    const [saving, setSaving] = useState(false);
    const [copy, setCopy] = useState(null);
    const [reveal, setReveal] = useState(false);
    const disabled = saving || busy;
    const unresolved = pair.refs.filter(ref => ref.options.some(option =>
        ref.normalize(option.value) !== ref.normalize(values[ref.key])));

    function preview(next) {
        setError('');
        try {
            setChanges(planReferences(pair, next));
            setValues(next);
            setStep('preview');
        } catch (e) {
            setError(e.message);
        }
    }

    async function prepare() {
        setSaving(true);
        setError('');
        try {
            const edits = changes.map(({fieldId, value}) => ({fieldId, value}));
            const result = await onExport({caseId: null, edits});
            validateCopy(workspace, result, changes);
            setCopy(result);
            setStep('ready');
        } catch (e) {
            setError(e.message || 'Não foi possível validar a cópia.');
        } finally {
            setSaving(false);
        }
    }

    function report() {
        const audit = {
            arquivos: pair.count,
            alteracoes: changes.map(({index, field}) => ({entrada: index, campo: field.name})),
            divergenciasComEvidencias: unresolved.map(ref => ref.label),
            outrosParesSemRevisao: pairs.length - 1
        };
        const url = URL.createObjectURL(new Blob([JSON.stringify(audit, null, 2)], {type: 'application/json'}));
        const link = document.createElement('a');
        link.href = url;
        link.download = 'relatorio-referencias.json';
        link.click();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
    }

    function generate() {
        const numbers = crypto.getRandomValues(new Uint32Array(2));
        const fresh = {
            calc: '8' + String(numbers[0]).padStart(14, '0'),
            group: crypto.randomUUID(),
            proposal: '9' + String(numbers[1]).padStart(11, '0')
        };
        setValues(Object.fromEntries(pair.refs.map(ref =>
            [ref.key, ref.options.length ? values[ref.key] : fresh[ref.key]])));
        setError('');
    }

    const ready = step === 'ready';
    const reviewing = step === 'preview' || ready;
    const warnings = [...new Set([...(workspace.warnings || []), ...(ready ? copy.warnings || [] : [])])];
    return <section className="reference-review" aria-labelledby="reference-title">
        <header>
            {ready ? <CheckCircle size={22}/> : <AlertTriangle size={22}/>}
            <h2 id="reference-title">{ready ? 'Cópia conferida' : reviewing ? 'Prévia das alterações'
                : 'Referências divergentes na massa HDI'}</h2>
        </header>
        {warnings.length > 0 && <details>
            <summary>Avisos do lote ({warnings.length})</summary>
            <ul>{warnings.map((warning, index) => <li key={index}>{warning}</li>)}</ul>
        </details>}
        {!reviewing && <>
            <p>A proposta pode buscar outra cotação ou perder o vínculo com a vistoria e o crivo.</p>
            {pairs.length > 1 && <label>Par para revisão
                <select disabled={disabled} value={selection} onChange={event => {
                    const index = Number(event.target.value);
                    setSelection(index);
                    setValues(suggested(pairs[index]));
                    setError('');
                }}>
                    {pairs.map((item, i) => <option value={i} key={i}>
                        Cotação {item.quote.index} · Proposta {item.proposal.index}
                    </option>)}
                </select>
            </label>}
            <div className="reference-table"><table>
                <thead><tr><th>Referência</th><th>Cotação · {pair.quote.index}</th>
                    <th>Proposta · {pair.proposal.index}</th><th>Conferência</th></tr></thead>
                <tbody>{pair.refs.map(ref => <tr key={ref.key}>
                    <th>{ref.label}</th>
                    <td>{ref.key === 'proposal' ? '—' : masked(pair.quote[ref.key]?.value)}</td>
                    <td>{masked(pair.proposal[ref.key]?.value)}</td>
                    <td className={ref.mismatch ? 'reference-alert' : ''}>{ref.mismatch ? 'Divergente' : 'Consistente'}
                        {ref.options.map(o => <small key={o.label}>{o.label} · {masked(o.value)}</small>)}</td>
                </tr>)}</tbody>
            </table></div>
            {pair.ambiguous && <p className="reference-alert">Vínculo ambíguo. Confira as entradas e escolha os valores manualmente.</p>}
            {step === 'manual' && <div className="reference-inputs">
                {pair.refs.map(ref => <label key={ref.key}>{ref.label}
                    <input value={values[ref.key]} disabled={disabled} autoComplete="off"
                        onChange={event => setValues({...values, [ref.key]: event.target.value})}/>
                    <select aria-label={'Origem de ' + ref.label} disabled={disabled} value=""
                        onChange={event => setValues({...values, [ref.key]: event.target.value})}>
                        <option value="" disabled>Usar valor de uma entrada</option>
                        {ref.targets.map(f => <option key={f.id} value={f.value}>
                            {f.id.startsWith(pair.quote.file.id + ':') ? 'Cotação' : 'Proposta'} · {masked(f.value)}
                        </option>)}
                        {ref.options.map(o => <option key={o.label} value={o.value}>{o.label} · {masked(o.value)}</option>)}
                    </select>
                </label>)}
            </div>}
            {step === 'manual' && pair.refs.some(ref => !ref.options.length) &&
                <button className="secondary" disabled={disabled} onClick={generate}>
                    Gerar referências fictícias sem retorno associado
                </button>}
        </>}
        {reviewing && <>
            <p>O ZIP inclui os {pair.count} arquivos sanitizados. A correção abrange o par selecionado.</p>
            <button className="secondary" onClick={() => setReveal(!reveal)}>
                {reveal ? 'Ocultar valores' : 'Mostrar valores'}
            </button>
            <div className="reference-table"><table>
                <thead><tr><th>Entrada</th><th>Campo</th><th>Atual</th><th>Novo</th></tr></thead>
                <tbody>{changes.map(({fieldId, field, value, index}) => <tr key={fieldId}>
                    <td>{index}</td><th>{field.name}</th><td>{reveal ? field.value : masked(field.value)}</td>
                    <td>{reveal ? value : masked(value)}</td>
                </tr>)}</tbody>
            </table></div>
            {unresolved.length > 0 && <p className="reference-alert" role="alert">
                Ainda há diferenças com outras entradas em {unresolved.map(r => r.label).join(', ')}.
            </p>}
            {pairs.length > 1 && <p>Outros pares precisam de revisão. Confira a cópia antes de reutilizá-la.</p>}
            {ready && <p role="status">As {changes.length} alterações foram conferidas nos arquivos de saída.</p>}
        </>}
        {error && <p role="alert" className="error">{error}</p>}
        <div className="reference-actions">
            {step === 'inspect' && <button disabled={disabled || pair.ambiguous} onClick={() => preview(suggested(pair))}>
                Corrigir automaticamente
            </button>}
            {step === 'manual' ? <button disabled={disabled} onClick={() => preview(values)}>Ver prévia</button>
                : <button className="secondary" disabled={disabled} onClick={() => {setError(''); setStep('manual')}}>
                    Revisar manualmente
                </button>}
            {step === 'preview' && <button disabled={disabled} onClick={prepare}>
                {saving ? 'Conferindo…' : 'Aplicar e validar cópia'}
            </button>}
            {ready && <>
                <button disabled={disabled} onClick={() => downloadWorkspace({...copy, name: 'massa-reconstruida.zip'})}>
                    <Download size={16}/> Baixar cópia
                </button>
                <button disabled={disabled} className="secondary" onClick={report}>Baixar relatório</button>
            </>}
            <button disabled={disabled} className="secondary" onClick={onKeep}>Manter referências originais</button>
            <button disabled={disabled} className="secondary" onClick={onCancel}>Cancelar</button>
        </div>
    </section>;
}
