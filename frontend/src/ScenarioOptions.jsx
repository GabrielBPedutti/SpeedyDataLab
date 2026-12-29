import React from 'react';
import RotuloDoCampo from './FieldLabel';
import {
    movementSections as secoesDoMovimento,
    paymentChoices as opcoesDePagamento,
    paymentLabels as rotulosDePagamento
} from './scenarioChoices';

function Campo({ label: rotulo, value: valor, onChange: aoAlterar, type: tipo = 'text', ...restante }) {
    return (
        <RotuloDoCampo label={rotulo}>
            <input type={tipo} value={valor ?? ''} onChange={evento => aoAlterar(evento.target.value)} {...restante} />
        </RotuloDoCampo>
    );
}

function ValorMonetario({ label: rotulo, value: valor, onChange: aoAlterar }) {
    return (
        <Campo
            label={rotulo}
            type="number"
            min="0"
            step="0.01"
            placeholder="Automático"
            value={valor === undefined ? '' : Number(valor) / 100}
            onChange={novoValor => aoAlterar(novoValor === '' ? undefined : Math.round(Number(novoValor) * 100))}
        />
    );
}

export default function OpcoesDoCenario({
    movement: movimento,
    options: opcoes,
    option: alterarOpcao,
    fields: campos,
    personTypes: tiposDePessoa = [],
    grouped: agrupados = false
}) {
    const secoes = secoesDoMovimento(movimento);
    const pagamentos = opcoesDePagamento(campos);
    const segurado = (
        <>
            {secoes.insured && (
                <RotuloDoCampo label="Segurado">
                    <select
                        aria-label="Segurado"
                        value={opcoes.personType || ''}
                        onChange={evento => alterarOpcao('personType', evento.target.value)}
                    >
                        <option value="">
                            {movimento === 'RENOVACAO' ? 'Apólice anterior' : 'Pessoa física (automático)'}
                        </option>
                        {tiposDePessoa.map(codigo => (
                            <option key={codigo} value={codigo}>
                                {{ 1: 'Pessoa física', 2: 'Pessoa jurídica' }[codigo] || codigo}
                            </option>
                        ))}
                    </select>
                </RotuloDoCampo>
            )}
            {secoes.insured && (
                <Campo
                    label="Documento"
                    value={opcoes.document}
                    onChange={novoValor => alterarOpcao('document', novoValor)}
                    placeholder="CPF / CNPJ automático"
                />
            )}
        </>
    );
    const pagamento = (
        <>
            {secoes.money && (
                <ValorMonetario
                    label="Prêmio líquido (R$)"
                    value={opcoes.premiumCents}
                    onChange={novoValor => alterarOpcao('premiumCents', novoValor)}
                />
            )}
            {secoes.money && (
                <Campo
                    label="Parcelas"
                    type="number"
                    min="1"
                    max="12"
                    placeholder="Automático"
                    value={opcoes.installments}
                    onChange={novoValor =>
                        alterarOpcao('installments', novoValor === '' ? undefined : Number(novoValor))
                    }
                />
            )}
            {secoes.money && pagamentos.length > 0 && (
                <RotuloDoCampo label="Pagamento">
                    <select
                        aria-label="Pagamento"
                        value={opcoes.paymentCode || ''}
                        onChange={evento => alterarOpcao('paymentCode', evento.target.value)}
                    >
                        <option value="">Automático / anterior</option>
                        {pagamentos.map(codigo => (
                            <option key={codigo} value={codigo}>
                                {rotulosDePagamento[codigo] || codigo}
                            </option>
                        ))}
                    </select>
                </RotuloDoCampo>
            )}
            {secoes.parcel && (
                <Campo
                    label="Número da parcela"
                    type="number"
                    min="1"
                    placeholder="Automático"
                    value={opcoes.parcelNumber}
                    onChange={novoValor => alterarOpcao('parcelNumber', novoValor)}
                />
            )}
        </>
    );
    const proposta = (
        <>
            {secoes.effect && (
                <Campo
                    label="Data de efeito"
                    type="date"
                    value={opcoes.effectDate}
                    onChange={novoValor => alterarOpcao('effectDate', novoValor)}
                />
            )}
        </>
    );
    const corretor = (
        <>
            {secoes.commission && (
                <Campo
                    label="Comissão (%)"
                    type="number"
                    min="0"
                    max="100"
                    step="0.01"
                    placeholder="Automática"
                    value={opcoes.commissionBasisPoints === undefined ? '' : opcoes.commissionBasisPoints / 100}
                    onChange={novoValor =>
                        alterarOpcao(
                            'commissionBasisPoints',
                            novoValor === '' ? undefined : Math.round(Number(novoValor) * 100)
                        )
                    }
                />
            )}
        </>
    );

    function grupo(rotulo, conteudo) {
        return (
            <details className="business-fields" data-subject={rotulo} key={rotulo}>
                <summary>{rotulo}</summary>
                <div className="form-grid">{conteudo}</div>
            </details>
        );
    }

    return (
        <>
            {agrupados ? (
                <>
                    {secoes.insured && grupo('Segurado', segurado)}
                    {(secoes.money || secoes.parcel) && grupo('Pagamento', pagamento)}
                    {secoes.effect && grupo('Proposta', proposta)}
                    {secoes.commission && grupo('Corretor', corretor)}
                </>
            ) : (
                <div className="form-grid scenario-basics">
                    {segurado}
                    {pagamento}
                    {proposta}
                    {corretor}
                </div>
            )}
            {secoes.vehicle && (
                <details className="business-fields" data-subject="Veículo">
                    <summary>{movimento === 'ENDOSSO' ? 'Alterar veículo' : 'Veículo'}</summary>
                    <div className="form-grid">
                        <Campo
                            label="Código FIPE"
                            value={opcoes.fipe}
                            onChange={novoValor => alterarOpcao('fipe', novoValor)}
                            placeholder="Automático"
                        />
                        <Campo
                            label="Ano do modelo"
                            type="number"
                            value={opcoes.modelYear}
                            onChange={novoValor => alterarOpcao('modelYear', novoValor)}
                            placeholder="Automático"
                        />
                        <Campo
                            label="Placa"
                            value={opcoes.plate}
                            onChange={novoValor => alterarOpcao('plate', novoValor)}
                            placeholder="Automática"
                        />
                        <Campo
                            label="Chassi"
                            maxLength={17}
                            value={opcoes.chassis}
                            onChange={novoValor => alterarOpcao('chassis', novoValor)}
                            placeholder="Automático"
                        />
                        <Campo
                            label="CEP de risco"
                            maxLength={8}
                            value={opcoes.postalCode}
                            onChange={novoValor => alterarOpcao('postalCode', novoValor)}
                            placeholder="Automático"
                        />
                    </div>
                </details>
            )}
            {secoes.insurance && (
                <details className="business-fields" data-subject="Coberturas">
                    <summary>
                        {movimento === 'ENDOSSO' ? 'Alterar limites de cobertura' : 'Limites de cobertura'}
                    </summary>
                    <div className="form-grid">
                        <ValorMonetario
                            label="Danos materiais (R$)"
                            value={opcoes.materialLimitCents}
                            onChange={novoValor => alterarOpcao('materialLimitCents', novoValor)}
                        />
                        <ValorMonetario
                            label="Danos corporais (R$)"
                            value={opcoes.bodilyLimitCents}
                            onChange={novoValor => alterarOpcao('bodilyLimitCents', novoValor)}
                        />
                    </div>
                </details>
            )}
            {secoes.dates && (
                <details className="business-fields" data-subject="Proposta">
                    <summary>Vigência</summary>
                    <div className="form-grid">
                        <Campo
                            label="Início da vigência"
                            type="date"
                            value={opcoes.startDate}
                            onChange={novoValor => alterarOpcao('startDate', novoValor)}
                        />
                        <Campo
                            label="Fim da vigência"
                            type="date"
                            value={opcoes.endDate}
                            onChange={novoValor => alterarOpcao('endDate', novoValor)}
                        />
                    </div>
                </details>
            )}
        </>
    );
}
