import test from 'node:test';import assert from 'node:assert/strict';
import {businessTheme,themedFields,labelTitle,businessValueFormat} from './businessFields.js';
test('SA XML co-broker fields appear in the broker group',()=>{
 for(const name of ['codCorretorSusepDemais28','percentualComissaoDemais28','CNPJCorretorDemais28','tipoCorretor28'])assert.equal(businessTheme({key:'xml.'+name,name,type:'String'}),'Corretor');
 assert.equal(themedFields([{key:'xml.codCorretorSusepDemais28',name:'codCorretorSusepDemais28',type:'String'}])[0].label,'Código SUSEP do co-corretor');
});
const field=name=>({key:'request.PropostaRequest.'+name,name,label:name,type:'String'});
test('catalogued quote coverages and renewal choices are visible',()=>{
 for(const name of ['CoberturaCarroReserva','DiasCarroReserva','CoberturaVidros','TipoAssistencia','DanosMorais','ValorAppMorte','ValorAppInvalidez'])assert.equal(businessTheme({...field(name),key:'request.CotacaoRequest.'+name}),'Coberturas');
 for(const name of ['ClasseBonus','IndicadorSeguroNovo','DataTerminoVigenciaSeguroAtual'])assert.equal(businessTheme(field(name)),'Proposta');
 assert.equal(businessTheme(field('DescontoContaCorrentePercentual')),'Pagamento');
 assert.equal(businessTheme({key:'xml.codigoCEPCirculacao20',name:'codigoCEPCirculacao20',type:'String'}),'Veículo');
 assert.equal(businessTheme(field('IndicadorDeficienteFisico')),'Proposta');
});
test('only source-proven field scales are applied',()=>{
 assert.deepEqual(businessValueFormat({...field('DanosMorais'),type:'Long'}),{unit:'R$',scale:100});
 assert.deepEqual(businessValueFormat({...field('DescontoContaCorrentePremio'),type:'Long'}),{unit:'R$',scale:100});
 assert.deepEqual(businessValueFormat(field('DescontoContaCorrentePercentual')),{unit:'%',scale:100});
 assert.deepEqual(businessValueFormat({key:'xml.valorRenda13',name:'valorRenda13',type:'String'}),{unit:'R$',scale:100});
 assert.deepEqual(businessValueFormat({...field('valorRenda13'),type:'String'}),{unit:'R$',scale:100});
 assert.equal(businessTheme({key:'xml.codigoCategoria28',name:'codigoCategoria28',type:'String'}),'Veículo');
 assert.deepEqual(businessValueFormat(field('percentualComissaoDemais28')),{unit:'%',scale:100000000});
 assert.deepEqual(businessValueFormat(field('PercentualFipe')),{unit:'',scale:1});
});
test('proposal and insured registers use business themes and hide technical fields',()=>{
 assert.equal(businessTheme(field('CodigoAtividade06')),'Proposta');assert.equal(businessTheme(field('NomeRazaoSocial10')),'Segurado');assert.equal(businessTheme(field('EstadoCivilPessoaFisica13')),'Segurado');assert.equal(businessTheme(field('CodigoUsoAuto20')),'Veículo');assert.equal(businessTheme(field('NomeCondutor26')),'Condutores');
 for(const name of ['Observacao07','TextoMensagem90','CodigoSeguradora','TipoRegistro05','Filler05','Senha'])assert.equal(businessTheme(field(name)),null);
});
test('hover identifies contract fields and duplicate return fields stay hidden',()=>{
 const fields=[field('NumeroCPFCGC10'),field('NomeRazaoSocial10'),{...field('NomeRazaoSocial10'),key:'batch.VOLTA.CL.nomeRazaoSocial10'}];assert.match(labelTitle(fields,'Documento'),/NumeroCPFCGC10/);assert.equal(themedFields(fields).filter(f=>f.theme==='Segurado').length,1);
});
