import unittest
from inventory import active_delphi, delphi_layouts

class DelphiInventoryTest(unittest.TestCase):
 def test_comments_do_not_add_fields_or_move_offsets(self):
  text="""constructor TProcesso.Create;
begin
 Secoes[0]:=TSPDSecaoTipado.Create('10',[
 TSPDDadoTipado.Create('Tipo',tdInteiro,2),
 // TSPDDadoTipado.Create('CEP antigo',tdTexto,8),
 { TSPDDadoTipado.Create('Campo removido',tdTexto,15), }
 (* TSPDDadoTipado.Create('Outro removido',tdTexto,7), *)
 TSPDDadoTipado.Create('CEP',tdTexto,8),
 TSPDDadoTipado.Create('Data nascimento',tdData,10,'YYYY-MM-DD')]);
end;
"""
  record=delphi_layouts(text,'repo','sha','unit.pas','SA')[0]['registros'][0]
  self.assertEqual([(f['inicio'],f['fim']) for f in record['campos']],[(1,2),(3,10),(11,20)])
  self.assertEqual(len(active_delphi(text)),len(text))
  self.assertEqual(active_delphi(text).count('\n'),text.count('\n'))
 def test_literals_are_preserved(self):
  text="'https://example.invalid/{x}' + 'a''//b' // comment\n(* hidden *)"
  clean=active_delphi(text)
  self.assertIn("'https://example.invalid/{x}'",clean)
  self.assertIn("'a''//b'",clean)
  self.assertNotIn('hidden',clean)

if __name__=='__main__': unittest.main()
