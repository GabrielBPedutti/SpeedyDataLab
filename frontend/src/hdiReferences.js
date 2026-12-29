import {decodeArtifact} from './artifactEncoding.js';

const quoteContracts = new Set(['CotacaoRequest', 'ACHDI-CotacaoRequest']);
const proposalContracts = new Set(['PropostaRequest', 'AC-PropostaRequest']);

export function hasReferencePair(entries) {
    return entries.some(e => quoteContracts.has(e.contract)) && entries.some(e => proposalContracts.has(e.contract));
}

const digits = value => String(value ?? '').replace(/^0+(?=\d)/, '');
const canonical = value => String(value ?? '').toUpperCase().replace(/[^A-Z0-9]/g, '');
const same = (a, b) => Boolean(a && b && a === b);
const numberKey = value => /^\d+$/.test(value) ? digits(value) : value;

function records(workspace) {
    const byId = new Map(workspace.files.map((file, index) => [
        file.id, {file, index: index + 1, fields: new Map(), product: ''}
    ]));
    for (const item of workspace.cases) {
        for (const movement of item.movements) {
            for (const group of movement.groups) {
                for (const field of group.fields) {
                    const record = byId.get(field.id.split(':')[0]);
                    if (!record) continue;
                    record.product = item.product;
                    const path = field.path.replace(/\[\d+\]/g, '');
                    record.fields.set(path, field);
                }
            }
        }
    }
    return [...byId.values()];
}

function request(record, proposal) {
    const get = key => record.fields.get('/' + key);
    const insurer = digits(get('CodigoSeguradora')?.value);
    if (insurer ? insurer !== '46' : record.product !== 'ACHDI') return null;
    return {
        ...record,
        calc: get(proposal ? 'NumeroCalculoAutocompara21' : 'NumeroCalculo'),
        group: get(proposal ? 'NumeroCotacaoAutocompara21' : 'NumeroCotacaoAutocompara'),
        proposal: proposal ? get('NumeroProposta05') : null,
        document: digits(canonical(get(proposal ? 'NumeroCPFCGC10' : 'NumeroDocumento')?.value)),
        plate: canonical(get(proposal ? 'NumeroPlacaAuto20' : 'Placa')?.value),
        vin: canonical(get(proposal ? 'NumeroChassi20' : 'Chassi')?.value)
    };
}

function evidence(record) {
    const contract = record.file.contract;
    const get = path => record.fields.get(path)?.value;
    const soap = (operation, direction, name) =>
        get('/Envelope/Body/' + operation + '/' + direction + '/Documento/' + name);
    if (['ACHDI-SOAP-CalcularCotacaoSantanderResponse', 'ACHDI-SOAP-CalcularCotacaoSantander'].includes(contract)) {
        const read = name => soap(contract.slice('ACHDI-SOAP-'.length),
            contract.endsWith('Response') ? 'dsSaida' : 'dsEntrada', name);
        return {calc: read('NumCotacaoExterno'), vin: canonical(read('Automovel/chassi')),
            plate: canonical(read('Automovel/Placa')), document: digits(canonical(read('Cliente/CPFCNPJ')))};
    }
    if (contract === 'ACHDI-SOAP-ConfPropostaSantanderResponse') {
        const read = name => soap('ConfPropostaSantanderResponse', 'dsSaida', name);
        // Only use the observed external calculation as a hint unless independently confirmed.
        return {calc: read('NumCotacaoExterno'), confirmation: true,
            vin: canonical(read('Automovel/chassi')), plate: canonical(read('Automovel/Placa')),
            document: digits(canonical(read('Cliente/CPFCNPJ')))};
    }
    if (contract === 'ACHDI-SOAP-ConfPropostaSantander') {
        // NumCotacaoExterno here is the internal Speedy ID, never the quotation key.
        const read = name => soap('ConfPropostaSantander', 'dsEntrada', name);
        return {proposal: read('NumPropCorretor'), vin: canonical(read('Automovel/chassi')),
            plate: canonical(read('Automovel/Placa')), document: digits(canonical(read('Cliente/CPFCNPJ')))};
    }
    if (contract === 'ACHDI-CotacaoResponse') {
        return {calc: get('/NumeroCalculo'), group: get('/NumeroCotacaoAutocompara'),
            vin: canonical(get('/Chassi')), plate: canonical(get('/Placa'))};
    }
    if (contract === 'AC-PropostaResponse' && record.product === 'ACHDI') {
        return {proposal: get('/NumeroProposta05')};
    }
    return null;
}

function conflicts(a, b) {
    return ['document', 'plate', 'vin'].some(k => a[k] && b[k] && a[k] !== b[k]);
}

function strong(a, b) {
    return same(a.document, b.document) && a.document !== '0'
        && (same(a.plate, b.plate) || same(a.vin, b.vin)) && !conflicts(a, b);
}

function reference(key, label, fields, sources) {
    const normalize = key === 'group' ? value => value : numberKey;
    const targets = fields.filter(Boolean);
    const options = sources.filter(s => s[key]).map(s => ({value: s[key], label: 'Entrada ' + s.index}));
    const fixed = new Set(options.map(o => normalize(o.value)));
    const values = new Set([...fixed, ...targets.map(f => normalize(f.value))]);
    return {key, label, targets, options, normalize, ambiguous: fixed.size > 1,
        suggested: options[0]?.value || targets[0]?.value || '',
        mismatch: values.size > 1 || targets.length !== fields.length || targets.some(f => !f.value)};
}

export function diagnoseHdi(workspace) {
    if (!hasReferencePair(workspace.files)) return [];
    const all = records(workspace);
    const quotes = all.filter(r => quoteContracts.has(r.file.contract)).map(r => request(r, false)).filter(Boolean);
    const proposals = all.filter(r => proposalContracts.has(r.file.contract)).map(r => request(r, true)).filter(Boolean);
    const single = quotes.length === 1 && proposals.length === 1;
    const sources = all.map(r => {
        const data = evidence(r);
        return data && {...data, index: r.index};
    }).filter(Boolean);
    const pairs = [];
    for (const proposal of proposals) {
        for (const quote of quotes) {
            const related = strong(quote, proposal);
            const byCalc = same(digits(quote.calc?.value), digits(proposal.calc?.value));
            const byGroup = same(quote.group?.value, proposal.group?.value);
            if (!single && !related && !byCalc && !byGroup) continue;
            if (!single && !byCalc && !byGroup && quotes.some(other =>
                same(digits(other.calc?.value), digits(proposal.calc?.value))
                && same(other.group?.value, proposal.group?.value))) continue;
            if (conflicts(quote, proposal) && !byCalc && !byGroup) continue;
            const relevant = sources.filter(s => !conflicts(quote, s) && !conflicts(proposal, s)
                && (single || strong(quote, s) || same(s.calc, quote.calc?.value)));
            const refs = [
                reference('calc', 'Número do cálculo', [quote.calc, proposal.calc], relevant),
                reference('group', 'Agrupador da cotação', [quote.group, proposal.group], relevant)
            ];
            if (proposal.proposal || relevant.some(s => s.proposal)) {
                refs.push(reference('proposal', 'Número da proposta', [proposal.proposal], relevant));
            }
            if (!refs.some(r => r.mismatch)) continue;
            const ambiguous = !single || !related || refs.some(r => r.ambiguous)
                || sources.length !== relevant.length
                || relevant.some(s => s.confirmation && s.calc
                    && !same(digits(s.calc), digits(quote.calc?.value))
                    && !relevant.some(other => !other.confirmation && same(digits(s.calc), digits(other.calc))))
                || relevant.some(s => !strong(quote, s) && !same(s.calc, quote.calc?.value));
            pairs.push({quote, proposal, refs, ambiguous, count: all.length});
        }
    }
    return pairs;
}

export function planReferences(pair, values) {
    const changes = [];
    for (const ref of pair.refs) {
        const value = values[ref.key] ?? '';
        if (ref.targets.length !== (ref.key === 'proposal' ? 1 : 2) || ref.targets.some(f => !f.editable)) {
            throw Error(ref.label + ' ausente ou sem edição permitida.');
        }
        if (ref.key === 'group') {
            if (!/^[A-Za-z0-9_-]{1,36}$/.test(value)) throw Error('Informe um agrupador de até 36 letras, números, _ ou -.');
        } else if (!/^\d{1,19}$/.test(value) || BigInt(value) < 1n || BigInt(value) > 9223372036854775807n) {
            throw Error(ref.label + ' deve ser um inteiro positivo de até 64 bits.');
        }
        for (const field of ref.targets) {
            if (ref.normalize(field.value) === ref.normalize(value)) continue;
            const next = field.type === 'number' && ref.key !== 'group' ? digits(value) : value;
            if (field.type === 'number' && !/^\d+$/.test(next)) throw Error(ref.label + ' exige valor numérico.');
            changes.push({fieldId: field.id, value: next, field, label: ref.label,
                index: field.id.startsWith(pair.quote.file.id + ':') ? pair.quote.index : pair.proposal.index});
        }
    }
    if (!changes.length) throw Error('Escolha ao menos uma alteração ou mantenha as referências originais.');
    return changes;
}

export function validateCopy(workspace, result, changes) {
    const files = new Map(result.files?.map(file => [file.id, file]));
    if (!result.contentBase64 || files.size !== workspace.files.length || result.files.length !== files.size) {
        throw Error('A cópia retornada está incompleta.');
    }
    for (const original of workspace.files) {
        const file = files.get(original.id);
        if (!file || file.name !== original.name || file.encoding !== original.encoding) {
            throw Error('Os arquivos da cópia divergem da seleção.');
        }
        const edits = changes.filter(change => change.fieldId.startsWith(file.id + ':'));
        if (!edits.length) {
            if (file.contentBase64 !== original.contentBase64) throw Error('Alteração fora da prévia.');
            continue;
        }
        const read = source => JSON.parse(decodeArtifact(source).replace(/^\uFEFF/, ''), (key, value, context) =>
            typeof value === 'number' && !Number.isSafeInteger(value) && context?.source
                ? {numericLiteral: context.source} : value);
        const json = read(file);
        const expected = read(original);
        for (const edit of edits) {
            const numeric = edit.field.type === 'number';
            if (numeric && !Number.isSafeInteger(Number(edit.value))) {
                expected[edit.field.name] = {numericLiteral: edit.value};
            } else {
                expected[edit.field.name] = numeric ? Number(edit.value) : edit.value;
            }
        }
        if (JSON.stringify(expected) !== JSON.stringify(json)) throw Error('O resultado diverge da prévia.');
    }
}
