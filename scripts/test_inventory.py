import unittest

from inventory import active_delphi, delphi_layouts


class DelphiInventoryTest(unittest.TestCase):
    def test_comments_do_not_add_fields_or_move_offsets(self):
        texto = """constructor TProcesso.Create;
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
        registro = delphi_layouts(texto, 'repo', 'sha', 'unit.pas', 'SA')[0]['registros'][0]
        offsets = [(campo['inicio'], campo['fim']) for campo in registro['campos']]
        self.assertEqual(offsets, [(1, 2), (3, 10), (11, 20)])

        texto_ativo = active_delphi(texto)
        self.assertEqual(len(texto_ativo), len(texto))
        self.assertEqual(texto_ativo.count('\n'), texto.count('\n'))

    def test_literals_are_preserved(self):
        texto = "'https://example.invalid/{x}' + 'a''//b' // comment\n(* hidden *)"
        texto_ativo = active_delphi(texto)
        self.assertIn("'https://example.invalid/{x}'", texto_ativo)
        self.assertIn("'a''//b'", texto_ativo)
        self.assertNotIn('hidden', texto_ativo)


if __name__ == '__main__':
    unittest.main()
