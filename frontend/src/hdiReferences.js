import { decodeArtifact as decodificarArtefato } from './artifactEncoding.js';

const contratosDeCotacao = new Set(['CotacaoRequest', 'ACHDI-CotacaoRequest']);
const contratosDeProposta = new Set(['PropostaRequest', 'AC-PropostaRequest']);

function hasParDeReferencias(entradas) {
    return (
        entradas.some(entradaAtual => contratosDeCotacao.has(entradaAtual.contract)) &&
        entradas.some(entradaAtual => contratosDeProposta.has(entradaAtual.contract))
    );
}

const removerZerosIniciais = valor => String(valor ?? '').replace(/^0+(?=\d)/, '');

const normalizarIdentificador = valor =>
    String(valor ?? '')
        .toUpperCase()
        .replace(/[^A-Z0-9]/g, '');

const isMesmoValor = (primeiroValor, segundoValor) =>
    Boolean(primeiroValor && segundoValor && primeiroValor === segundoValor);

const normalizarNumero = valor => (/^\d+$/.test(valor) ? removerZerosIniciais(valor) : valor);

function coletarRegistros(areaDeTrabalho) {
    const registrosPorId = new Map(
        areaDeTrabalho.files.map((arquivo, indice) => [
            arquivo.id,
            { file: arquivo, index: indice + 1, fields: new Map(), product: '' }
        ])
    );

    // Uma divergência pode separar o par em casos distintos. O prefixo do campo identifica o arquivo de origem.
    for (const item of areaDeTrabalho.cases) {
        for (const movimento of item.movements) {
            for (const grupo of movimento.groups) {
                for (const campo of grupo.fields) {
                    const registro = registrosPorId.get(campo.id.split(':')[0]);
                    if (!registro) {
                        continue;
                    }

                    registro.product = item.product;

                    const caminho = campo.path.replace(/\[\d+\]/g, '');

                    registro.fields.set(caminho, campo);
                }
            }
        }
    }

    return [...registrosPorId.values()];
}

function lerRequisicao(registro, isProposta) {
    const obterCampo = chave => registro.fields.get('/' + chave);
    const seguradora = removerZerosIniciais(obterCampo('CodigoSeguradora')?.value);

    if (seguradora ? seguradora !== '46' : registro.product !== 'ACHDI') {
        return null;
    }

    return {
        ...registro,
        calc: obterCampo(isProposta ? 'NumeroCalculoAutocompara21' : 'NumeroCalculo'),
        group: obterCampo(isProposta ? 'NumeroCotacaoAutocompara21' : 'NumeroCotacaoAutocompara'),
        proposal: isProposta ? obterCampo('NumeroProposta05') : null,
        document: removerZerosIniciais(
            normalizarIdentificador(obterCampo(isProposta ? 'NumeroCPFCGC10' : 'NumeroDocumento')?.value)
        ),
        plate: normalizarIdentificador(obterCampo(isProposta ? 'NumeroPlacaAuto20' : 'Placa')?.value),
        vin: normalizarIdentificador(obterCampo(isProposta ? 'NumeroChassi20' : 'Chassi')?.value)
    };
}

function obterEvidencia(registro) {
    const contrato = registro.file.contract;
    const obterCampo = caminho => registro.fields.get(caminho)?.value;
    const soap = (operacao, direcao, nome) =>
        obterCampo('/Envelope/Body/' + operacao + '/' + direcao + '/Documento/' + nome);

    if (['ACHDI-SOAP-CalcularCotacaoSantanderResponse', 'ACHDI-SOAP-CalcularCotacaoSantander'].includes(contrato)) {
        const ler = nome =>
            soap(contrato.slice('ACHDI-SOAP-'.length), contrato.endsWith('Response') ? 'dsSaida' : 'dsEntrada', nome);

        return {
            calc: ler('NumCotacaoExterno'),
            vin: normalizarIdentificador(ler('Automovel/chassi')),
            plate: normalizarIdentificador(ler('Automovel/Placa')),
            document: removerZerosIniciais(normalizarIdentificador(ler('Cliente/CPFCNPJ')))
        };
    }

    if (contrato === 'ACHDI-SOAP-ConfPropostaSantanderResponse') {
        const ler = nome => soap('ConfPropostaSantanderResponse', 'dsSaida', nome);

        // O retorno da confirmação só pode orientar a correção automática se outra fonte confirmar o cálculo.
        return {
            calc: ler('NumCotacaoExterno'),
            confirmation: true,
            vin: normalizarIdentificador(ler('Automovel/chassi')),
            plate: normalizarIdentificador(ler('Automovel/Placa')),
            document: removerZerosIniciais(normalizarIdentificador(ler('Cliente/CPFCNPJ')))
        };
    }

    if (contrato === 'ACHDI-SOAP-ConfPropostaSantander') {
        // No pedido de confirmação, NumCotacaoExterno contém o ID interno do Speedy, não a chave da cotação.
        const ler = nome => soap('ConfPropostaSantander', 'dsEntrada', nome);

        return {
            proposal: ler('NumPropCorretor'),
            vin: normalizarIdentificador(ler('Automovel/chassi')),
            plate: normalizarIdentificador(ler('Automovel/Placa')),
            document: removerZerosIniciais(normalizarIdentificador(ler('Cliente/CPFCNPJ')))
        };
    }

    if (contrato === 'ACHDI-CotacaoResponse') {
        return {
            calc: obterCampo('/NumeroCalculo'),
            group: obterCampo('/NumeroCotacaoAutocompara'),
            vin: normalizarIdentificador(obterCampo('/Chassi')),
            plate: normalizarIdentificador(obterCampo('/Placa'))
        };
    }

    if (contrato === 'AC-PropostaResponse' && registro.product === 'ACHDI') {
        return { proposal: obterCampo('/NumeroProposta05') };
    }

    return null;
}

function hasConflitoDeIdentidade(primeiroValor, segundoValor) {
    return ['document', 'plate', 'vin'].some(
        chaveIdentidade =>
            primeiroValor[chaveIdentidade] &&
            segundoValor[chaveIdentidade] &&
            primeiroValor[chaveIdentidade] !== segundoValor[chaveIdentidade]
    );
}

function hasVinculoForte(primeiroValor, segundoValor) {
    return (
        isMesmoValor(primeiroValor.document, segundoValor.document) &&
        primeiroValor.document !== '0' &&
        (isMesmoValor(primeiroValor.plate, segundoValor.plate) || isMesmoValor(primeiroValor.vin, segundoValor.vin)) &&
        !hasConflitoDeIdentidade(primeiroValor, segundoValor)
    );
}

function montarReferencia(chave, rotulo, campos, fontes) {
    const normalizar = chave === 'group' ? valor => valor : normalizarNumero;
    const camposDeDestino = campos.filter(Boolean);
    const opcoes = fontes
        .filter(fonte => fonte[chave])
        .map(fonte => ({ value: fonte[chave], label: 'Entrada ' + fonte.index }));
    const valoresFixos = new Set(opcoes.map(opcaoAtual => normalizar(opcaoAtual.value)));
    const valores = new Set([...valoresFixos, ...camposDeDestino.map(campoAtual => normalizar(campoAtual.value))]);

    return {
        key: chave,
        label: rotulo,
        targets: camposDeDestino,
        options: opcoes,
        normalize: normalizar,
        ambiguous: valoresFixos.size > 1,
        suggested: opcoes[0]?.value || camposDeDestino[0]?.value || '',
        mismatch:
            valores.size > 1 ||
            camposDeDestino.length !== campos.length ||
            camposDeDestino.some(campoAtual => !campoAtual.value)
    };
}

function diagnosticarReferenciasHdi(areaDeTrabalho) {
    if (!hasParDeReferencias(areaDeTrabalho.files)) {
        return [];
    }

    const todosRegistros = coletarRegistros(areaDeTrabalho);
    const cotacoes = todosRegistros
        .filter(registroAtual => contratosDeCotacao.has(registroAtual.file.contract))
        .map(registroAtual => lerRequisicao(registroAtual, false))
        .filter(Boolean);
    const propostas = todosRegistros
        .filter(registroAtual => contratosDeProposta.has(registroAtual.file.contract))
        .map(registroAtual => lerRequisicao(registroAtual, true))
        .filter(Boolean);
    const isParUnico = cotacoes.length === 1 && propostas.length === 1;
    const fontes = todosRegistros
        .map(registroAtual => {
            const dados = obterEvidencia(registroAtual);
            return dados && { ...dados, index: registroAtual.index };
        })
        .filter(Boolean);
    const pares = [];

    for (const proposta of propostas) {
        for (const cotacao of cotacoes) {
            const isVinculoConfirmado = hasVinculoForte(cotacao, proposta);
            const isMesmoCalculo = isMesmoValor(
                removerZerosIniciais(cotacao.calc?.value),
                removerZerosIniciais(proposta.calc?.value)
            );
            const isMesmoAgrupador = isMesmoValor(cotacao.group?.value, proposta.group?.value);

            if (!isParUnico && !isVinculoConfirmado && !isMesmoCalculo && !isMesmoAgrupador) {
                continue;
            }
            if (
                !isParUnico &&
                !isMesmoCalculo &&
                !isMesmoAgrupador &&
                cotacoes.some(
                    outro =>
                        isMesmoValor(
                            removerZerosIniciais(outro.calc?.value),
                            removerZerosIniciais(proposta.calc?.value)
                        ) && isMesmoValor(outro.group?.value, proposta.group?.value)
                )
            ) {
                continue;
            }

            if (hasConflitoDeIdentidade(cotacao, proposta) && !isMesmoCalculo && !isMesmoAgrupador) {
                continue;
            }

            const evidenciasRelevantes = fontes.filter(
                fonte =>
                    !hasConflitoDeIdentidade(cotacao, fonte) &&
                    !hasConflitoDeIdentidade(proposta, fonte) &&
                    (isParUnico || hasVinculoForte(cotacao, fonte) || isMesmoValor(fonte.calc, cotacao.calc?.value))
            );
            const referencias = [
                montarReferencia('calc', 'Número do cálculo', [cotacao.calc, proposta.calc], evidenciasRelevantes),
                montarReferencia('group', 'Agrupador da cotação', [cotacao.group, proposta.group], evidenciasRelevantes)
            ];

            if (proposta.proposal || evidenciasRelevantes.some(fonte => fonte.proposal)) {
                referencias.push(
                    montarReferencia('proposal', 'Número da proposta', [proposta.proposal], evidenciasRelevantes)
                );
            }

            if (!referencias.some(referenciaAtual => referenciaAtual.mismatch)) {
                continue;
            }

            const isAmbiguo =
                !isParUnico ||
                !isVinculoConfirmado ||
                referencias.some(referenciaAtual => referenciaAtual.ambiguous) ||
                fontes.length !== evidenciasRelevantes.length ||
                evidenciasRelevantes.some(
                    fonte =>
                        fonte.confirmation &&
                        fonte.calc &&
                        !isMesmoValor(removerZerosIniciais(fonte.calc), removerZerosIniciais(cotacao.calc?.value)) &&
                        !evidenciasRelevantes.some(
                            outro =>
                                !outro.confirmation &&
                                isMesmoValor(removerZerosIniciais(fonte.calc), removerZerosIniciais(outro.calc))
                        )
                ) ||
                evidenciasRelevantes.some(
                    fonte => !hasVinculoForte(cotacao, fonte) && !isMesmoValor(fonte.calc, cotacao.calc?.value)
                );

            pares.push({
                quote: cotacao,
                proposal: proposta,
                refs: referencias,
                ambiguous: isAmbiguo,
                count: todosRegistros.length
            });
        }
    }

    return pares;
}

function planejarReferencias(par, valores) {
    const alteracoes = [];

    for (const referencia of par.refs) {
        const valor = valores[referencia.key] ?? '';

        if (
            referencia.targets.length !== (referencia.key === 'proposal' ? 1 : 2) ||
            referencia.targets.some(campoAtual => !campoAtual.editable)
        ) {
            throw Error(referencia.label + ' ausente ou sem edição permitida.');
        }

        if (referencia.key === 'group') {
            if (!/^[A-Za-z0-9_-]{1,36}$/.test(valor)) {
                throw Error('Informe um agrupador de até 36 letras, números, _ ou -.');
            }
        } else if (!/^\d{1,19}$/.test(valor) || BigInt(valor) < 1n || BigInt(valor) > 9223372036854775807n) {
            throw Error(referencia.label + ' deve ser um inteiro positivo de até 64 bits.');
        }

        for (const campo of referencia.targets) {
            if (referencia.normalize(campo.value) === referencia.normalize(valor)) {
                continue;
            }

            const proximo = campo.type === 'number' && referencia.key !== 'group' ? removerZerosIniciais(valor) : valor;

            if (campo.type === 'number' && !/^\d+$/.test(proximo)) {
                throw Error(referencia.label + ' exige valor numérico.');
            }

            alteracoes.push({
                fieldId: campo.id,
                value: proximo,
                field: campo,
                label: referencia.label,
                index: campo.id.startsWith(par.quote.file.id + ':') ? par.quote.index : par.proposal.index
            });
        }
    }

    if (!alteracoes.length) {
        throw Error('Escolha ao menos uma alteração ou mantenha as referências originais.');
    }

    return alteracoes;
}

function validarCopia(areaDeTrabalho, resultado, alteracoes) {
    const arquivos = new Map(resultado.files?.map(arquivo => [arquivo.id, arquivo]));

    if (
        !resultado.contentBase64 ||
        arquivos.size !== areaDeTrabalho.files.length ||
        resultado.files.length !== arquivos.size
    ) {
        throw Error('A cópia retornada está incompleta.');
    }

    for (const original of areaDeTrabalho.files) {
        const arquivo = arquivos.get(original.id);
        if (!arquivo || arquivo.name !== original.name || arquivo.encoding !== original.encoding) {
            throw Error('Os arquivos da cópia divergem da seleção.');
        }

        const edicoes = alteracoes.filter(alteracao => alteracao.fieldId.startsWith(arquivo.id + ':'));

        if (!edicoes.length) {
            if (arquivo.contentBase64 !== original.contentBase64) {
                throw Error('Alteração fora da prévia.');
            }

            continue;
        }

        // IDs de 64 bits podem perder precisão como Number. Compare o literal original quando disponível.
        const ler = origem =>
            JSON.parse(decodificarArtefato(origem).replace(/^\uFEFF/, ''), (chave, valor, contexto) =>
                typeof valor === 'number' && !Number.isSafeInteger(valor) && contexto?.source
                    ? { numericLiteral: contexto.source }
                    : valor
            );
        const json = ler(arquivo);
        const esperado = ler(original);

        for (const edicao of edicoes) {
            const isNumerico = edicao.field.type === 'number';

            if (isNumerico && !Number.isSafeInteger(Number(edicao.value))) {
                esperado[edicao.field.name] = { numericLiteral: edicao.value };
            } else {
                esperado[edicao.field.name] = isNumerico ? Number(edicao.value) : edicao.value;
            }
        }

        if (JSON.stringify(esperado) !== JSON.stringify(json)) {
            throw Error('O resultado diverge da prévia.');
        }
    }
}

export {
    hasParDeReferencias as hasReferencePair,
    diagnosticarReferenciasHdi as diagnoseHdi,
    planejarReferencias as planReferences,
    validarCopia as validateCopy
};
