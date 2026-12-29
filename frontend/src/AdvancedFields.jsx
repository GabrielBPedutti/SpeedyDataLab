import React, { useState } from 'react';
import {
    themes as temas,
    themedFields as agruparCamposPorTema,
    isCoBrokerField as isCampoDeCorretagem,
    businessValueFormat as formatoDoValorDeNegocio
} from './businessFields';

function EntradaAvancada({ campo, valor, isBloqueado, aoEditar }) {
    if (campo.allowedValues?.length) {
        return (
            <select
                disabled={isBloqueado}
                value={valor ?? ''}
                onChange={evento => aoEditar(campo.key, evento.target.value)}
            >
                <option value="">Automático</option>
                {campo.allowedValues.map(opcao => (
                    <option key={opcao} value={opcao}>
                        {opcao}
                    </option>
                ))}
            </select>
        );
    }

    const { unit: unidade, scale: escala } = formatoDoValorDeNegocio(campo);
    const isNumerico = unidade === 'R$' || unidade === '%';
    const valorExibido = isNumerico && valor !== undefined ? Number(valor) / escala : (valor ?? '');

    function alterarValor(evento) {
        const entrada = evento.target.value;
        // O contrato recebe centavos ou frações de percentual na escala específica do campo.
        const valorDoContrato = entrada !== '' && isNumerico ? String(Math.round(Number(entrada) * escala)) : entrada;
        aoEditar(campo.key, valorDoContrato);
    }

    return (
        <input
            disabled={isBloqueado}
            type={isNumerico ? 'number' : 'text'}
            step={isNumerico ? '0.01' : undefined}
            min={isNumerico ? '0' : undefined}
            max={unidade === '%' ? '100' : undefined}
            value={valorExibido}
            maxLength={campo.maxLength || undefined}
            onChange={alterarValor}
            placeholder="Automático"
        />
    );
}

export default function CamposAvancados({
    fields: campos,
    overrides: substituicoes,
    onChange: aoAlterar,
    imported: importado,
    extras: adicionais = {}
}) {
    const [busca, setBusca] = useState('');
    const visiveis = agruparCamposPorTema(campos).filter(campoAtual =>
        `${campoAtual.label} ${campoAtual.name}`.toLowerCase().includes(busca.toLowerCase())
    );

    function editar(chave, valor) {
        const proximo = { ...substituicoes };

        if (valor === '') {
            delete proximo[chave];
        } else {
            proximo[chave] = valor;
        }

        aoAlterar(proximo);
    }

    return (
        <div className="advanced-themes">
            <label>
                Buscar campo
                <input
                    type="search"
                    value={busca}
                    onChange={evento => setBusca(evento.target.value)}
                    placeholder="Nome, uso do veículo, garagem…"
                />
            </label>
            {temas.map(tema => {
                const lista = visiveis.filter(campoAtual => campoAtual.theme === tema);

                return lista.length || adicionais[tema] ? (
                    <details className="business-fields" data-subject={tema} key={tema} open={busca ? true : undefined}>
                        <summary>{tema}</summary>
                        <div className="form-grid">
                            {adicionais[tema]}
                            {lista.map(campo => {
                                const { unit: unidade } = formatoDoValorDeNegocio(campo);

                                return (
                                    <label key={campo.key} title={campo.javaName || campo.name || campo.key}>
                                        {campo.label}
                                        {unidade === 'R$' || unidade === '%' ? ' (' + unidade + ')' : ''}
                                        <EntradaAvancada
                                            campo={campo}
                                            valor={substituicoes[campo.key]}
                                            isBloqueado={importado && !isCampoDeCorretagem(campo)}
                                            aoEditar={editar}
                                        />
                                    </label>
                                );
                            })}
                        </div>
                    </details>
                ) : null;
            })}
        </div>
    );
}
