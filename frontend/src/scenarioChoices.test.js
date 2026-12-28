import test from 'node:test';
import assert from 'node:assert/strict';
import {paymentChoices,movementSections} from './scenarioChoices.js';
test('payment choices come from active channel fields, not a global guessed domain',()=>{
 assert.deepEqual(paymentChoices([{key:'batch.IDA.06.codigoFormaPagamento',allowedValues:['02','05','06']}]),['02','05','06']);
 assert.deepEqual(paymentChoices([{key:'request.PropostaRequest.CodigoFormaPagamento06',allowedValues:['01','02','04','05']}]),['01','02','04','05']);
 assert.deepEqual(paymentChoices([]),[]);
});
test('movement forms show meaningful choices and avoid insurance fields on financial/cancellation movements',()=>{
 assert.equal(movementSections('EMISSAO').insured,true);
 assert.equal(movementSections('ENDOSSO').vehicle,true);
 assert.equal(movementSections('RENOVACAO').dates,true);
 assert.equal(movementSections('CANCELAMENTO').money,false);
 assert.equal(movementSections('CANCELAMENTO').effect,true);
 assert.equal(movementSections('PARCELA').parcel,true);
 assert.equal(movementSections('PARCELA').vehicle,false);
 assert.equal(movementSections('COMISSAO').commission,true);
 assert.equal(movementSections('COTACAO').insurance,true);
 assert.equal(movementSections('COTACAO').commission,true);
 assert.equal(movementSections('COTACAO').money,false);
});
