const normalizar = textoOriginal =>
    textoOriginal
        .normalize('NFD')
        .replace(/[\u0300-\u036f]/g, '')
        .toLowerCase()
        .replace(/[^a-z0-9]/g, '');

const temas = ['Proposta', 'Segurado', 'Veículo', 'Condutores', 'Coberturas', 'Pagamento', 'Corretor'];

const isCampoDeCorretagem = campo =>
    /^(cnpjcorretor(?:demais|santander)|codcorretorsusep(?:demais|santander)|percentualcomissao(?:demais|santander)?|indicadorcorretorprincipal|tipocorretor)28$/.test(
        normalizar(campo.name || '')
    );

function formatoDoValorDeNegocio(campo) {
    const nome = normalizar(campo.name || '');
    if (isCampoDeCorretagem(campo) && nome.startsWith('percentualcomissao')) {
        return { unit: '%', scale: 100000000 };
    }
    if (nome === 'descontocontacorrentepercentual') {
        return { unit: '%', scale: 100 };
    }
    if (
        nome === 'descontocontacorrentepremio' ||
        nome === 'valorrenda13' ||
        (campo.key?.startsWith('xml.') &&
            ['valorseguradocobertura50', 'valorpremiocobertura50', 'valortotalparcela15', 'valorfranquia50'].includes(
                nome
            ))
    ) {
        return { unit: 'R$', scale: 100 };
    }

    if (
        (/^valor/.test(nome) || /^danos(materiais|corporais|morais)$/.test(nome)) &&
        ['Long', 'Integer', 'BigDecimal', 'NUMERO', 'DECIMAL'].includes(campo.type)
    ) {
        return { unit: 'R$', scale: 100 };
    }

    return { unit: '', scale: 1 };
}

const coletarRegistros = {
    '05': 'Proposta',
    '06': 'Proposta',
    '08': 'Pagamento',
    10: 'Segurado',
    11: 'Segurado',
    13: 'Segurado',
    14: 'Segurado',
    15: 'Pagamento',
    20: 'Veículo',
    21: 'Veículo',
    22: 'Veículo',
    24: 'Pagamento',
    25: 'Veículo',
    26: 'Condutores',
    27: 'Segurado',
    28: 'Corretor',
    50: 'Coberturas',
    CL: 'Segurado',
    CT: 'Proposta',
    IT: 'Veículo',
    CD: 'Condutores',
    CC: 'Coberturas',
    CR: 'Pagamento',
    P2: 'Pagamento',
    C4: 'Corretor',
    PE: 'Veículo'
};

const isOculto =
    /filler|ignorar|tiporegistro|tipoderegistro|sequencial|sequencia|quantidadederegistro|login|senha|token|autentic|webservice|observacao|mensagem|url|transmissao|codigoseguradora$|codigodaseguradora$|codigosusep/;

const camposBasicos =
    /^(codigotipopessoa|numerodocumento|tipopessoa|tipopessoasegurado|tipodepessoa|numeroplacaauto|placa|chassi|numerochassi|codigofipe|fipe|anomodelo|codigoformapagamento|formadepagamento|formapagamento|quantidadeparcelas|numerodeparcelas|valorpremioliquido|valordopremioliquido|percentualcomissao|percentualcomissaocalculopremio|percentualdecomissaocorretagem|danosmateriais|danoscorporais|numeroproposta|numerodaproposta|codigodaproposta|numeroapolice|numerodaapolice|numerosucursal|sucursal|carteira|numerocpfcgc|numerodocpfoucgc|datadenascimento|datanascimento|datadenascimentodoclienteddmmaaaa|datainiciovigenciaproposta|datafimvigenciaproposta)$/;

function temaDeNegocio(campo) {
    if (isCampoDeCorretagem(campo)) {
        return 'Corretor';
    }

    const chave = campo.key || '';
    const valorBruto = campo.name || chave.split('.').at(-1) || campo.label || '';
    const nome = normalizar(valorBruto).replace(/\d+$/, '');

    if (isOculto.test(nome) || camposBasicos.test(nome) || campo.type?.startsWith('List')) {
        return null;
    }

    const registro = chave.startsWith('batch.') ? chave.split('.')[2] : valorBruto.match(/(\d{2})$/)?.[1];

    if (chave.startsWith('xml.') && nome === 'codigocategoria') {
        return 'Veículo';
    }
    if (['HE', 'TR', '01', '02', '90', '99'].includes(registro)) {
        return null;
    }
    if (/corretor|comissao/.test(nome)) {
        return 'Corretor';
    }
    if (
        /contacorrente|contaparadebito|banco|agencia|pagadorterceiro|cartaocredito|diadebito|parcela|pagamento|cobranca|vencimento/.test(
            nome
        ) ||
        /Parcela/.test(chave)
    ) {
        return 'Pagamento';
    }

    if (/condutor|motorista|conjuge/.test(nome)) {
        return 'Condutores';
    }
    if (
        /cobertura|franquia|danosmateriais|danoscorporais|danosmorais|appmorte|appinvalidez|assistencia|carroreserva|vidros|despesaextraordinaria|paralisacao|perdafaturamento/.test(
            nome
        ) ||
        /Cobertura/.test(chave)
    ) {
        return 'Coberturas';
    }

    if (/bonus|seguroanterior|seguronovo|renovacao|vigenciaseguroatual|pacote|desconto/.test(nome)) {
        return 'Proposta';
    }
    if (
        /veiculo|auto|garagem|combustivel|uso|fipe|blindag|kitgas|equipamento|carroceria|molicar|acessorio/.test(nome)
    ) {
        return 'Veículo';
    }

    if (
        /segurado|cliente|cpf|cnpj|nome|endereco|logradouro|bairro|cidade|municipio|telefone|contato|email|nascimento|profissao|estadocivil|sexo|residencia/.test(
            nome
        )
    ) {
        return 'Segurado';
    }

    return coletarRegistros[registro] || 'Proposta';
}

const acentos = {
    Codigo: 'Código',
    Numero: 'Número',
    Razao: 'Razão',
    Endereco: 'Endereço',
    Comissao: 'Comissão',
    Profissao: 'Profissão',
    Importancia: 'Importância',
    Veiculo: 'Veículo',
    Combustivel: 'Combustível',
    Matricula: 'Matrícula',
    Apolice: 'Apólice',
    Beneficiario: 'Beneficiário',
    Fisica: 'Física',
    Juridica: 'Jurídica'
};

function rotuloDeNegocio(campo) {
    const rotulosDeCorretor = {
        cnpjcorretordemais28: 'CNPJ do co-corretor',
        cnpjcorretorsantander28: 'CNPJ do corretor Santander',
        codcorretorsusepdemais28: 'Código SUSEP do co-corretor',
        codcorretorsusepsantander28: 'Código SUSEP Santander',
        percentualcomissaodemais28: 'Comissão do co-corretor',
        percentualcomissaosantander28: 'Comissão Santander',
        percentualcomissao28: 'Comissão do registro 28',
        indicadorcorretorprincipal28: 'Corretor principal',
        tipocorretor28: 'Tipo de corretor'
    };
    if (isCampoDeCorretagem(campo)) {
        return rotulosDeCorretor[normalizar(campo.name)];
    }

    let nome = (campo.label || campo.name || '')
        .replace(/\d{2}$/, '')
        .replace(/([a-zà-ú])([A-Z])/g, '$1 $2')
        .replace(/([A-Z])([A-Z][a-z])/g, '$1 $2');

    nome = nome
        .split(' ')
        .map(palavra => acentos[palavra] || palavra)
        .join(' ');

    return nome.charAt(0).toUpperCase() + nome.slice(1);
}

function agruparCamposPorTema(campos) {
    const chavesVistas = new Set();
    const hasRequisicao = campos.some(campoAtual => campoAtual.key?.startsWith('request.'));

    return campos
        .filter(campo => {
            if (hasRequisicao && campo.key?.startsWith('batch.VOLTA.')) {
                return false;
            }

            const tema = temaDeNegocio(campo);
            const nome = normalizar(campo.name || campo.label || '');

            if (!tema || chavesVistas.has(nome)) {
                return false;
            }

            chavesVistas.add(nome);

            return true;
        })
        .map(campo => ({ ...campo, theme: temaDeNegocio(campo), label: rotuloDeNegocio(campo) }));
}

const rotulos = {
    Segurado: /tipo.*pessoa/,
    'Prêmio líquido (R$)': /valor.*premio.*liquido/,
    Parcelas: /quantidadeparcelas|numerodeparcelas/,
    Pagamento: /forma.*pagamento/,
    'Código FIPE': /fipe/,
    'Ano do modelo': /anomodelo/,
    Placa: /placa/,
    Chassi: /chassi/,
    'CEP de risco': /cep.*risco|cepproposta|ceppernoite/,
    'Danos materiais (R$)': /valor.*segurado.*cobertura|importancia.*segurada/,
    'Danos corporais (R$)': /valor.*segurado.*cobertura|importancia.*segurada/,
    'Início da vigência': /data.*inicio.*vigencia/,
    'Fim da vigência': /data.*(fim|final|termino).*vigencia/,
    'Número da proposta': /numero.*proposta/,
    'Número da apólice': /numero.*apolice/,
    Sucursal: /sucursal/,
    Carteira: /carteira/,
    'Comissão (%)': /percentual.*comissao/,
    'Data de nascimento': /data.*nascimento/,
    'Número do endosso': /numero.*endosso/,
    'Data de efeito': /data.*(endosso|cancelamento)/,
    'Número da parcela': /numero.*parcela/,
    Documento: /cpf|cnpj|cgc/
};

function tituloDoRotulo(campos, rotulo) {
    const padrao = rotulos[rotulo];

    return padrao
        ? [
              ...new Set(
                  campos
                      .filter(campoAtual => padrao.test(normalizar(campoAtual.name || campoAtual.label || '')))
                      .map(campoAtual => campoAtual.javaName || campoAtual.name || campoAtual.key)
              )
          ].join('\n')
        : rotulo;
}

export {
    temas as themes,
    isCampoDeCorretagem as isCoBrokerField,
    formatoDoValorDeNegocio as businessValueFormat,
    temaDeNegocio as businessTheme,
    rotuloDeNegocio as businessLabel,
    agruparCamposPorTema as themedFields,
    tituloDoRotulo as labelTitle
};
