"""Inventaria referências Git em leitura e grava os artefatos no DataLab."""

import argparse
import json
import re
import subprocess
import unicodedata
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[1]
REPOSITORIOS = {
    'ACSA': ['autocompara2-java-1589', 'autocompara-SA-AC-Delphi'],
    'ACAllianz': ['autocompara2-java-5177', 'autocompara-delphi-5177'],
    'ACHDI': ['autocompara2-java-6572', 'autocompara-delphi-6572'],
    'ACZurich': ['autocompara2-java-6203'],
    'SA': ['santanderauto-delphi-1589'],
}
PROCESSAMENTO_SA = 'MCS/Speedy_SantanderAutoXE7/Speedy_AutoCompara_Conversora_Prop/UProcessamento.pas'
PROCESSAMENTOS_NUMERICOS = {
    'SA': PROCESSAMENTO_SA,
    'ACSA': 'MCS/Speedy_SantanderAutoCompara/Speedy_AutoCompara_Conversora_Prop/UProcessamento.pas',
    'ACHDI': PROCESSAMENTO_SA,
    'ACAllianz': PROCESSAMENTO_SA,
}
DADO_TIPADO = r"TSPDDadoTipado\.Create\('((?:[^']|'')*)',\s*(\w+),\s*(\d+)(?:,\s*'([^']*)')?"


def git(repositorio, *argumentos):
    return subprocess.check_output(['git', '-C', str(repositorio), *argumentos], stderr=subprocess.PIPE)


def ler_fonte(repositorio, referencia, caminho):
    conteudo = git(repositorio, 'show', f'{referencia}:{caminho}')
    try:
        return conteudo.decode('utf-8-sig')
    except UnicodeDecodeError:
        return conteudo.decode('cp1252', errors='replace')


def classificar_campo(nome):
    nome_normalizado = nome.lower()
    dados_sinteticos = ['nome', 'logradouro', 'bairro', 'email', 'telefone', 'cpf', 'cnpj', 'chassi', 'placa']
    if any(campo in nome_normalizado for campo in dados_sinteticos):
        return 'SYNTHETIC'
    if any(campo in nome_normalizado for campo in ['produto', 'cobertura', 'pagamento', 'pacote']):
        return 'OPERATOR'
    return 'DERIVED'


def active_delphi(text):
    # Troca comentários por espaços para manter as posições e preservar os literais.
    padrao = r"'(?:[^']|'')*'|//[^\r\n]*|\{.*?\}|\(\*.*?\*\)"

    def preservar_literal(correspondencia):
        trecho = correspondencia.group()
        if trecho.startswith("'"):
            return trecho
        return re.sub(r'[^\r\n]', ' ', trecho)

    return re.sub(padrao, preservar_literal, text, flags=re.S)


def delphi_layouts(text, repo, sha, path, product):
    texto_ativo = active_delphi(text)
    layouts = []
    for construtor in re.finditer(r'^constructor\s+(\w+)\.Create(?:\([^\n]*\))?\s*;', texto_ativo, re.M):
        corpo = texto_ativo[construtor.end():]
        proxima_rotina = re.search(r'^(?:constructor|destructor|function|procedure)\s+', corpo, re.M)
        if proxima_rotina:
            corpo = corpo[:proxima_rotina.start()]

        registros = []
        for secao in re.finditer(r"TSPDSecaoTipado\.Create\('([^']+)',\s*\[(.*?)\]\)", corpo, re.S):
            codigo = secao.group(1)
            if len(codigo) != 2:
                continue

            campos = []
            inicio = 1
            for dado in re.finditer(DADO_TIPADO, secao.group(2)):
                rotulo, tipo, largura_texto, formato = dado.groups()
                largura = int(largura_texto)
                rotulo_ascii = unicodedata.normalize('NFKD', rotulo).encode('ascii', 'ignore').decode()
                palavras = re.findall(r'[A-Za-z0-9]+', rotulo_ascii)
                nome = 'filler'
                if palavras:
                    nome = palavras[0].lower() + ''.join(palavra[:1].upper() + palavra[1:] for palavra in palavras[1:])

                posicao = construtor.end() + secao.start() + dado.start()
                campos.append({
                    'nome': nome,
                    'aliases': [rotulo],
                    'inicio': inicio,
                    'fim': inicio + largura - 1,
                    'tipo': {'tdInteiro': 'NUMERO', 'tdDecimal': 'DECIMAL', 'tdData': 'DATA'}.get(tipo, 'TEXTO'),
                    'format': formato,
                    'policy': classificar_campo(rotulo),
                    'required': None,
                    'status': 'LAYOUT_ONLY',
                    'valoresPermitidos': [],
                    'source': {
                        'repo': repo,
                        'commit': sha,
                        'path': path,
                        'line': texto_ativo[:posicao].count('\n') + 1,
                    },
                })
                inicio += largura

            if campos:
                registros.append({'codigo': codigo, 'campos': campos})

        if registros:
            layouts.append({
                'nome': product + '-' + construtor.group(1),
                'tipo': 'DELPHI',
                'registros': registros,
                'source': {'repo': repo, 'commit': sha, 'path': path},
                'ordemRegistros': [registro['codigo'] for registro in registros],
            })

    return layouts


def extrair_regras_setters(texto):
    texto_ativo = re.sub(r'/\*.*?\*/|//[^\n]*', '', texto, flags=re.S)
    regras = {}
    for setter in re.finditer(r'public\s+void\s+set(\w+)\s*\([^)]*\)\s*\{', texto_ativo):
        # Conta chaves internas para chegar ao fim do setter, incluindo blocos condicionais.
        inicio = setter.end()
        profundidade = 1
        cursor = inicio
        while cursor < len(texto_ativo) and profundidade:
            caractere = texto_ativo[cursor]
            profundidade += (caractere == '{') - (caractere == '}')
            cursor += 1

        corpo = texto_ativo[inicio:cursor - 1]
        dominio = re.search(r',\s*(\w+)\.class', corpo)
        tamanho = re.search(r'validarTamanhoCampo\([^;]*?,\s*(\d+)\s*,', corpo, re.S)
        regras[setter.group(1).lower()] = {
            'required': bool(re.search(r'\bverificarCampoObrigatorio\(', corpo)),
            'conditional': bool(re.search(r'\bif\s*\(', corpo)),
            'domain': dominio.group(1) if dominio else None,
            'maxLength': int(tamanho.group(1)) if tamanho else None,
            'rule': corpo.strip(),
        }

    return regras


def escrever_campos_xml_sa(base, destino):
    repositorio_sa = base / 'santanderauto-delphi-1589'
    revisao_sa = git(repositorio_sa, 'rev-parse', 'main').decode().strip()
    campos_xml = {}
    diretorio_xml = 'MCS/Speedy_SantanderAutoXE7/WsSpeedy_AutoProp/Units_UsoComumProp/'
    caminhos_xml = [diretorio_xml + 'uPropostaGeral.pas', diretorio_xml + 'uPropostaGeralProdutoMNR.pas']
    padrao_xpath = (
        r"\b(?:oxmlSantander\w*|oxmlEntrada\w*|xmlEntradaSantander)(?:\.n)?"
        r"\s*\[\s*'//([A-Za-z_][A-Za-z0-9_/]*)'"
    )
    for caminho_xml in caminhos_xml:
        texto_xml = ler_fonte(repositorio_sa, revisao_sa, caminho_xml)
        for acesso in re.finditer(padrao_xpath, texto_xml, re.I):
            nome = acesso.group(1).split('/')[-1]
            campos_xml.setdefault(nome, {
                'name': nome,
                'source': {
                    'repo': 'santanderauto-delphi-1589',
                    'commit': revisao_sa,
                    'path': caminho_xml,
                    'line': texto_xml[:acesso.start()].count('\n') + 1,
                },
                'status': 'XML_ACCESS_IN_CODE',
            })

    for nome in ['CNPJCorretorDemais28', 'CNPJCorretorSantander28']:
        campos_xml.setdefault(nome, {
            'name': nome,
            'status': 'EXPLICIT_XML_PRIVACY_POLICY',
            'policy': 'DOCUMENT',
            'reason': 'CNPJ do corretor substituido; conversor SA usa codigo SUSEP para vinculo',
        })
    campos_xml.setdefault('indicadorCorretorPrincipal28', {
        'name': 'indicadorCorretorPrincipal28',
        'status': 'EXPLICIT_XML_PRIVACY_POLICY',
        'policy': 'PRESERVE',
        'reason': 'Indicador do XML legado observado; consumo pelo runtime nao confirmado',
    })

    documento = {'fields': sorted(campos_xml.values(), key=lambda campo: campo['name'])}
    (destino / 'xml-sa-fields.json').write_text(json.dumps(documento, ensure_ascii=False, indent=2), encoding='utf-8')


def inventariar_contratos_compartilhados(base):
    repositorio = base / 'autocompara2-java-shared'
    revisao = git(repositorio, 'rev-parse', 'main').decode().strip()
    caminhos = git(repositorio, 'ls-tree', '-r', '--name-only', revisao).decode().splitlines()
    caminho_dominios = next(caminho for caminho in caminhos if caminho.endswith('/DominiosSantander.java'))
    dominios = {}
    texto_dominios = ler_fonte(repositorio, revisao, caminho_dominios)
    padrao_enum = r'public enum (\w+)\s*\{(.*?)(?=\n\s*(?:private|public|protected))'
    for dominio in re.finditer(padrao_enum, texto_dominios, re.S):
        dominios[dominio.group(1)] = re.findall(r'\w+\s*\(\s*"([^"]*)"', dominio.group(2))

    contratos = []
    padrao_request = r'(?:Cotacao|Crivo|Vistoria|Proposta\w*)Request\.java$'
    padrao_campo = r'@JsonProperty\("([^"]+)"\)\s*(?:@[^\n]+\s*)*(?:private|protected|public)\s+([\w<>]+)\s+(\w+)\s*;'
    for caminho in caminhos:
        if '/entidades/santander/' not in caminho or not re.search(padrao_request, caminho):
            continue

        texto_classe = ler_fonte(repositorio, revisao, caminho)
        classe = Path(caminho).stem
        caminho_validador = next((item for item in caminhos if item.endswith('/' + classe + 'Validador.java')), None)
        texto_validador = ler_fonte(repositorio, revisao, caminho_validador) if caminho_validador else ''
        regras = extrair_regras_setters(texto_validador)
        campos = []
        for campo in re.finditer(padrao_campo, texto_classe):
            nome_json, tipo, nome_java = campo.groups()
            regra = regras.get(nome_java.lower(), {})
            dominio = dominios.get(regra.get('domain'), [])
            campos.append({
                'name': nome_json,
                'javaName': nome_java,
                'type': tipo,
                'policy': classificar_campo(nome_json),
                'allowedValues': dominio,
                **regra,
                'source': {
                    'repo': repositorio.name,
                    'commit': revisao,
                    'path': caminho,
                    'line': texto_classe[:campo.start()].count('\n') + 1,
                },
                'validationSource': {'path': caminho_validador, 'status': 'EXTRACTED_REQUIRES_RUNTIME_CHECK'},
            })

        if campos:
            contratos.append({'id': classe, 'fields': campos})

    fonte = {'repo': repositorio.name, 'commit': revisao, 'role': 'shared-validation'}
    return contratos, dominios, fonte


def inventariar_fonte_produto(base, produto, nome, layouts_extraidos):
    repositorio = base / nome
    revisao = git(repositorio, 'rev-parse', 'main').decode().strip()
    caminhos = git(repositorio, 'ls-tree', '-r', '--name-only', revisao).decode().splitlines()
    is_java = 'java' in nome
    seguradora = {'ACSA': '1589', 'ACAllianz': '5177', 'ACHDI': '6572', 'ACZurich': '6203', 'SA': '1589'}[produto]
    processamento_numerico = PROCESSAMENTOS_NUMERICOS.get(produto)
    evidencias = []
    campos_delphi = []
    for caminho in caminhos:
        is_recurso_java = caminho.endswith('Resource' + seguradora + '.java') and '/src/main/java/' in caminho
        is_tradutora_delphi = (
            caminho.endswith('/UProcessamentoTipado' + seguradora + '.pas') and '/DLL_Tradutora_Proposta/' in caminho
        )
        is_fonte_ativa = is_recurso_java if is_java else is_tradutora_delphi or caminho == processamento_numerico
        if not is_fonte_ativa:
            continue

        texto = ler_fonte(repositorio, revisao, caminho)
        for numero_linha, linha in enumerate(texto.splitlines(), 1):
            if (is_java and '@Path(' in linha) or (not is_java and 'function ProcessaArquivo' in linha):
                evidencias.append({'path': caminho, 'line': numero_linha, 'declaration': linha.strip()})
        if not is_java:
            layouts_extraidos.extend(delphi_layouts(texto, nome, revisao, caminho, produto))
            for dado in re.finditer(DADO_TIPADO, active_delphi(texto)):
                rotulo, tipo, largura, formato = dado.groups()
                campos_delphi.append({
                    'name': rotulo.replace("''", "'"),
                    'type': tipo,
                    'length': int(largura),
                    'format': formato,
                    'policy': classificar_campo(rotulo),
                    'required': None,
                    'status': 'LAYOUT_ONLY',
                    'source': {
                        'repo': nome,
                        'commit': revisao,
                        'path': caminho,
                        'line': texto[:dado.start()].count('\n') + 1,
                    },
                })

    especializacoes = []
    for caminho in caminhos:
        if is_java and caminho.endswith('/ValidadorEntrada.java') and '/proposta/' in caminho:
            texto = ler_fonte(repositorio, revisao, caminho)
            especializacoes.extend(
                {'field': campo, **regra, 'source': {'repo': nome, 'commit': revisao, 'path': caminho}}
                for campo, regra in extrair_regras_setters(texto).items()
            )

    return {
        'repo': nome,
        'product': produto,
        'commit': revisao,
        'evidence': evidencias,
        'overrides': especializacoes,
        'fields': campos_delphi,
    }


def capacidades_produto(produto):
    movimentos_online = ['COTACAO', 'CRIVO', 'VISTORIA']
    movimentos_batch = ['ENDOSSO', 'CANCELAMENTO', 'RENOVACAO', 'PARCELA', 'COMISSAO', 'RECUSA']
    if produto == 'ACZurich':
        canais = ['JSON']
        movimentos = ['EMISSAO'] + movimentos_online
    elif produto == 'SA':
        canais = ['XML', 'BATCH']
        movimentos = ['EMISSAO'] + movimentos_batch
    else:
        canais = ['JSON', 'BATCH']
        movimentos = ['EMISSAO'] + movimentos_online + movimentos_batch

    return {
        'id': produto,
        'label': produto,
        'channels': canais,
        'profiles': ['RCF', 'CASCO'] if produto == 'SA' else ['PADRAO'],
        'movements': movimentos,
        'boundary': 'JAVA' if produto == 'ACZurich' else 'BATCH',
        'status': 'INVENTORIED',
        'runtimeValidated': False,
    }


def mesclar_layouts(base, layouts_extraidos):
    repositorio = base / 'QueryTipada'
    revisao = git(repositorio, 'rev-parse', 'main').decode().strip()
    layouts = json.loads(ler_fonte(repositorio, revisao, 'src/main/resources/layouts/delphi-migrado.json'))
    for layout in layouts['layouts']:
        for registro in layout['registros']:
            for campo in registro['campos']:
                campo['policy'] = classificar_campo(campo['nome'])
                campo['required'] = None
                campo['status'] = 'LAYOUT_ONLY'

                # A regra SA complementa o layout migrado quando código, faixa e alias coincidem.
                for layout_extraido in layouts_extraidos:
                    if not layout_extraido['nome'].startswith('SA-'):
                        continue
                    for registro_extraido in layout_extraido['registros']:
                        if registro_extraido['codigo'] != registro['codigo']:
                            continue
                        for campo_extraido in registro_extraido['campos']:
                            if (
                                campo_extraido['inicio'] == campo['inicio']
                                and campo_extraido['fim'] == campo['fim']
                                and any(
                                    alias.strip().lower() == alias_extraido.strip().lower()
                                    for alias in campo.get('aliases', [])
                                    for alias_extraido in campo_extraido['aliases']
                                )
                            ):
                                campo['format'] = campo_extraido.get('format')
                                campo['source'] = campo_extraido['source']

    layouts['layouts'].extend(layouts_extraidos)
    return layouts, {'repo': 'QueryTipada', 'commit': revisao}


def escrever_relatorio(fontes, contratos):
    relatorio = [
        '# Inventário da main',
        '',
        f'{len(fontes) - 1} repositórios de produto; {len(contratos)} contratos compartilhados.',
        '',
    ]
    for fonte in fontes:
        relatorio += [f"## {fonte['repo']}", f"Commit: `{fonte['commit']}`", '']
        for evidencia in fonte.get('evidence', []):
            relatorio.append(f"- `{evidencia['path']}:{evidencia['line']}` — {evidencia['declaration']}")
        relatorio += [
            f"Campos de layout: {len(fonte.get('fields', []))}; "
            f"especializações Java: {len(fonte.get('overrides', []))}.",
            '',
        ]

    relatorio += [
        '## Limites',
        'Zurich termina no Java. Campos de layout nao equivalem a regras de negocio confirmadas.',
        'Detalhamento campo a campo: `src/main/resources/catalog/inventory.json` e `layouts.json`.',
    ]
    (RAIZ / 'docs').mkdir(exist_ok=True)
    (RAIZ / 'docs/INVENTARIO.md').write_text('\n'.join(relatorio), encoding='utf-8')


def main(base):
    destino = RAIZ / 'src/main/resources/catalog'
    destino.mkdir(parents=True, exist_ok=True)
    escrever_campos_xml_sa(base, destino)

    contratos, dominios, fonte_compartilhada = inventariar_contratos_compartilhados(base)
    fontes = [fonte_compartilhada]
    capacidades = []
    layouts_extraidos = []
    for produto, repositorios in REPOSITORIOS.items():
        for nome in repositorios:
            fontes.append(inventariar_fonte_produto(base, produto, nome, layouts_extraidos))
        capacidades.append(capacidades_produto(produto))

    layouts, fonte_layouts = mesclar_layouts(base, layouts_extraidos)
    catalogo = {
        'schemaVersion': 1,
        'products': capacidades,
        'sources': fontes,
        'contracts': contratos,
        'domains': dominios,
        'layoutSource': fonte_layouts,
        'warnings': [
            'Metadados extraidos estaticamente; obrigatoriedade null significa desconhecida, nao opcional.',
            'Geracao deve ser validada no runtime antes de certificacao de negocio.',
        ],
    }
    for nome, documento in [('inventory.json', catalogo), ('layouts.json', layouts)]:
        (destino / nome).write_text(json.dumps(documento, ensure_ascii=False, indent=2), encoding='utf-8')

    escrever_relatorio(fontes, contratos)
    print(json.dumps({
        'repositories': len(fontes) - 1,
        'contracts': len(contratos),
        'fields': sum(len(contrato['fields']) for contrato in contratos),
        'layouts': len(layouts['layouts']),
    }))


if __name__ == '__main__':
    analisador = argparse.ArgumentParser()
    analisador.add_argument('--repos-root', type=Path, default=Path('C:/GIT'))
    main(analisador.parse_args().repos_root)
