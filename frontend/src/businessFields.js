const normalize=s=>s.normalize('NFD').replace(/[\u0300-\u036f]/g,'').toLowerCase().replace(/[^a-z0-9]/g,'');
export const themes=['Proposta','Segurado','Veículo','Condutores','Coberturas','Pagamento','Corretor'];
export const isCoBrokerField=field=>/^(cnpjcorretor(?:demais|santander)|codcorretorsusep(?:demais|santander)|percentualcomissao(?:demais|santander)?|indicadorcorretorprincipal|tipocorretor)28$/.test(normalize(field.name||''));
export function businessValueFormat(field){
 const name=normalize(field.name||'');
 if(isCoBrokerField(field)&&name.startsWith('percentualcomissao'))return {unit:'%',scale:100000000};
 if(name==='descontocontacorrentepercentual')return {unit:'%',scale:100};
 if(name==='descontocontacorrentepremio'||name==='valorrenda13'||field.key?.startsWith('xml.')&&['valorseguradocobertura50','valorpremiocobertura50','valortotalparcela15','valorfranquia50'].includes(name))return {unit:'R$',scale:100};
 if((/^valor/.test(name)||/^danos(materiais|corporais|morais)$/.test(name))&&['Long','Integer','BigDecimal','NUMERO','DECIMAL'].includes(field.type))return {unit:'R$',scale:100};
 return {unit:'',scale:1};
}
const records={'05':'Proposta','06':'Proposta','08':'Pagamento','10':'Segurado','11':'Segurado','13':'Segurado','14':'Segurado','15':'Pagamento','20':'Veículo','21':'Veículo','22':'Veículo','24':'Pagamento','25':'Veículo','26':'Condutores','27':'Segurado','28':'Corretor','50':'Coberturas',CL:'Segurado',CT:'Proposta',IT:'Veículo',CD:'Condutores',CC:'Coberturas',CR:'Pagamento',P2:'Pagamento',C4:'Corretor',PE:'Veículo'};
const hidden=/filler|ignorar|tiporegistro|tipoderegistro|sequencial|sequencia|quantidadederegistro|login|senha|token|autentic|webservice|observacao|mensagem|url|transmissao|codigoseguradora$|codigodaseguradora$|codigosusep/;
const basic=/^(codigotipopessoa|numerodocumento|tipopessoa|tipopessoasegurado|tipodepessoa|numeroplacaauto|placa|chassi|numerochassi|codigofipe|fipe|anomodelo|codigoformapagamento|formadepagamento|formapagamento|quantidadeparcelas|numerodeparcelas|valorpremioliquido|valordopremioliquido|percentualcomissao|percentualcomissaocalculopremio|percentualdecomissaocorretagem|danosmateriais|danoscorporais|numeroproposta|numerodaproposta|codigodaproposta|numeroapolice|numerodaapolice|numerosucursal|sucursal|carteira|numerocpfcgc|numerodocpfoucgc|datadenascimento|datanascimento|datadenascimentodoclienteddmmaaaa|datainiciovigenciaproposta|datafimvigenciaproposta)$/;
export function businessTheme(field){
 if(isCoBrokerField(field))return 'Corretor';
 const key=field.key||'',raw=field.name||key.split('.').at(-1)||field.label||'',name=normalize(raw).replace(/\d+$/,'');
 if(hidden.test(name)||basic.test(name)||field.type?.startsWith('List'))return null;
 const record=key.startsWith('batch.')?key.split('.')[2]:raw.match(/(\d{2})$/)?.[1];
 if(key.startsWith('xml.')&&name==='codigocategoria')return 'Veículo';
 if(['HE','TR','01','02','90','99'].includes(record))return null;
 if(/corretor|comissao/.test(name))return 'Corretor';
 if(/contacorrente|contaparadebito|banco|agencia|pagadorterceiro|cartaocredito|diadebito|parcela|pagamento|cobranca|vencimento/.test(name)||/Parcela/.test(key))return 'Pagamento';
 if(/condutor|motorista|conjuge/.test(name))return 'Condutores';
 if(/cobertura|franquia|danosmateriais|danoscorporais|danosmorais|appmorte|appinvalidez|assistencia|carroreserva|vidros|despesaextraordinaria|paralisacao|perdafaturamento/.test(name)||/Cobertura/.test(key))return 'Coberturas';
 if(/bonus|seguroanterior|seguronovo|renovacao|vigenciaseguroatual|pacote|desconto/.test(name))return 'Proposta';
 if(/veiculo|auto|garagem|combustivel|uso|fipe|blindag|kitgas|equipamento|carroceria|molicar|acessorio/.test(name))return 'Veículo';
 if(/segurado|cliente|cpf|cnpj|nome|endereco|logradouro|bairro|cidade|municipio|telefone|contato|email|nascimento|profissao|estadocivil|sexo|residencia/.test(name))return 'Segurado';
 return records[record]||'Proposta';
}
const accents={Codigo:'Código',Numero:'Número',Razao:'Razão',Endereco:'Endereço',Comissao:'Comissão',Profissao:'Profissão',Importancia:'Importância',Veiculo:'Veículo',Combustivel:'Combustível',Matricula:'Matrícula',Apolice:'Apólice',Beneficiario:'Beneficiário',Fisica:'Física',Juridica:'Jurídica'};
export function businessLabel(field){const brokerLabels={cnpjcorretordemais28:'CNPJ do co-corretor',cnpjcorretorsantander28:'CNPJ do corretor Santander',codcorretorsusepdemais28:'Código SUSEP do co-corretor',codcorretorsusepsantander28:'Código SUSEP Santander',percentualcomissaodemais28:'Comissão do co-corretor',percentualcomissaosantander28:'Comissão Santander',percentualcomissao28:'Comissão do registro 28',indicadorcorretorprincipal28:'Corretor principal',tipocorretor28:'Tipo de corretor'};if(isCoBrokerField(field))return brokerLabels[normalize(field.name)];let name=(field.label||field.name||'').replace(/\d{2}$/,'').replace(/([a-zà-ú])([A-Z])/g,'$1 $2').replace(/([A-Z])([A-Z][a-z])/g,'$1 $2');name=name.split(' ').map(word=>accents[word]||word).join(' ');return name.charAt(0).toUpperCase()+name.slice(1);}
export function themedFields(fields){const seen=new Set(),hasRequest=fields.some(f=>f.key?.startsWith('request.'));return fields.filter(field=>{if(hasRequest&&field.key?.startsWith('batch.VOLTA.'))return false;const theme=businessTheme(field),name=normalize(field.name||field.label||'');if(!theme||seen.has(name))return false;seen.add(name);return true}).map(field=>({...field,theme:businessTheme(field),label:businessLabel(field)}));}
const labels={Segurado:/tipo.*pessoa/, 'Prêmio líquido (R$)':/valor.*premio.*liquido/,Parcelas:/quantidadeparcelas|numerodeparcelas/,Pagamento:/forma.*pagamento/,'Código FIPE':/fipe/,'Ano do modelo':/anomodelo/,Placa:/placa/,Chassi:/chassi/,'CEP de risco':/cep.*risco|cepproposta|ceppernoite/,'Danos materiais (R$)':/valor.*segurado.*cobertura|importancia.*segurada/,'Danos corporais (R$)':/valor.*segurado.*cobertura|importancia.*segurada/,'Início da vigência':/data.*inicio.*vigencia/,'Fim da vigência':/data.*(fim|final|termino).*vigencia/,'Número da proposta':/numero.*proposta/,'Número da apólice':/numero.*apolice/,Sucursal:/sucursal/,Carteira:/carteira/,'Comissão (%)':/percentual.*comissao/,'Data de nascimento':/data.*nascimento/,'Número do endosso':/numero.*endosso/,'Data de efeito':/data.*(endosso|cancelamento)/,'Número da parcela':/numero.*parcela/,Documento:/cpf|cnpj|cgc/};
export function labelTitle(fields,label){const pattern=labels[label];return pattern?[...new Set(fields.filter(f=>pattern.test(normalize(f.name||f.label||''))).map(f=>f.javaName||f.name||f.key))].join('\n'):label;}
