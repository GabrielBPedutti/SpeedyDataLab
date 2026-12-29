import test from 'node:test';
import assert from 'node:assert/strict';
import {
    businessTheme as temaDeNegocio,
    themedFields as agruparCamposPorTema,
    labelTitle as tituloDoRotulo,
    businessValueFormat as formatoDoValorDeNegocio
} from './businessFields.js';

test('SA XML co-broker fields appear in the broker group', () => {
    for (const nome of [
        'codCorretorSusepDemais28',
        'percentualComissaoDemais28',
        'CNPJCorretorDemais28',
        'tipoCorretor28'
    ]) {
        assert.equal(temaDeNegocio({ key: 'xml.' + nome, name: nome, type: 'String' }), 'Corretor');
    }

    assert.equal(
        agruparCamposPorTema([
            { key: 'xml.codCorretorSusepDemais28', name: 'codCorretorSusepDemais28', type: 'String' }
        ])[0].label,
        'Código SUSEP do co-corretor'
    );
});

const campo = nome => ({ key: 'request.PropostaRequest.' + nome, name: nome, label: nome, type: 'String' });

test('catalogued quote coverages and renewal choices are visible', () => {
    for (const nome of [
        'CoberturaCarroReserva',
        'DiasCarroReserva',
        'CoberturaVidros',
        'TipoAssistencia',
        'DanosMorais',
        'ValorAppMorte',
        'ValorAppInvalidez'
    ]) {
        assert.equal(temaDeNegocio({ ...campo(nome), key: 'request.CotacaoRequest.' + nome }), 'Coberturas');
    }

    for (const nome of ['ClasseBonus', 'IndicadorSeguroNovo', 'DataTerminoVigenciaSeguroAtual']) {
        assert.equal(temaDeNegocio(campo(nome)), 'Proposta');
    }

    assert.equal(temaDeNegocio(campo('DescontoContaCorrentePercentual')), 'Pagamento');
    assert.equal(
        temaDeNegocio({ key: 'xml.codigoCEPCirculacao20', name: 'codigoCEPCirculacao20', type: 'String' }),
        'Veículo'
    );
    assert.equal(temaDeNegocio(campo('IndicadorDeficienteFisico')), 'Proposta');
});

test('only source-proven field scales are applied', () => {
    assert.deepEqual(formatoDoValorDeNegocio({ ...campo('DanosMorais'), type: 'Long' }), { unit: 'R$', scale: 100 });
    assert.deepEqual(formatoDoValorDeNegocio({ ...campo('DescontoContaCorrentePremio'), type: 'Long' }), {
        unit: 'R$',
        scale: 100
    });
    assert.deepEqual(formatoDoValorDeNegocio(campo('DescontoContaCorrentePercentual')), { unit: '%', scale: 100 });
    assert.deepEqual(formatoDoValorDeNegocio({ key: 'xml.valorRenda13', name: 'valorRenda13', type: 'String' }), {
        unit: 'R$',
        scale: 100
    });
    assert.deepEqual(formatoDoValorDeNegocio({ ...campo('valorRenda13'), type: 'String' }), { unit: 'R$', scale: 100 });
    assert.equal(temaDeNegocio({ key: 'xml.codigoCategoria28', name: 'codigoCategoria28', type: 'String' }), 'Veículo');
    assert.deepEqual(formatoDoValorDeNegocio(campo('percentualComissaoDemais28')), { unit: '%', scale: 100000000 });
    assert.deepEqual(formatoDoValorDeNegocio(campo('PercentualFipe')), { unit: '', scale: 1 });
});

test('proposal and insured registers use business themes and hide technical fields', () => {
    assert.equal(temaDeNegocio(campo('CodigoAtividade06')), 'Proposta');
    assert.equal(temaDeNegocio(campo('NomeRazaoSocial10')), 'Segurado');
    assert.equal(temaDeNegocio(campo('EstadoCivilPessoaFisica13')), 'Segurado');
    assert.equal(temaDeNegocio(campo('CodigoUsoAuto20')), 'Veículo');
    assert.equal(temaDeNegocio(campo('NomeCondutor26')), 'Condutores');

    for (const nome of ['Observacao07', 'TextoMensagem90', 'CodigoSeguradora', 'TipoRegistro05', 'Filler05', 'Senha']) {
        assert.equal(temaDeNegocio(campo(nome)), null);
    }
});

test('hover identifies contract fields and duplicate return fields stay hidden', () => {
    const campos = [
        campo('NumeroCPFCGC10'),
        campo('NomeRazaoSocial10'),
        { ...campo('NomeRazaoSocial10'), key: 'batch.VOLTA.CL.nomeRazaoSocial10' }
    ];
    assert.match(tituloDoRotulo(campos, 'Documento'), /NumeroCPFCGC10/);
    assert.equal(agruparCamposPorTema(campos).filter(campoAtual => campoAtual.theme === 'Segurado').length, 1);
});
