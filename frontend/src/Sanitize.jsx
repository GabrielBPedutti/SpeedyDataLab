import React, { useState } from 'react';
import { FileText, FileArchive, ScanLine, ShieldCheck, Download, LockKeyhole } from 'lucide-react';
import SanitizacaoDeZip from './ZipSanitize';
import SanitizacaoDeArquivo from './FileSanitize';

const passos = [
    [ScanLine, 'Identificação', 'O sistema reconhece o formato e o layout do arquivo.'],
    [ShieldCheck, 'Substituição', 'Os campos pessoais mapeados recebem dados fictícios.'],
    [Download, 'Download', 'O arquivo é baixado automaticamente. Revise o relatório antes de compartilhar.']
];

export default function Sanitizacao() {
    const [modo, setModo] = useState('file');

    return (
        <>
            <section className="upload-panel">
                <div className="type-bar" role="group" aria-label="Tipo de arquivo">
                    {[
                        [FileText, 'file', 'Arquivo individual'],
                        [FileArchive, 'zip', 'Pacote ZIP']
                    ].map(([Icone, id, rotulo]) => (
                        <button key={id} aria-pressed={modo === id} onClick={() => setModo(id)}>
                            <Icone size={18} />
                            {rotulo}
                        </button>
                    ))}
                </div>
                <div hidden={modo !== 'file'}>
                    <SanitizacaoDeArquivo />
                </div>
                <div hidden={modo !== 'zip'}>
                    <SanitizacaoDeZip />
                </div>
                <div className="privacy">
                    <LockKeyhole size={15} />
                    {modo === 'file'
                        ? 'O processamento é local e o arquivo original permanece intacto.'
                        : 'O ZIP é processado localmente. Revise os nomes dos arquivos antes de compartilhar.'}
                </div>
            </section>
            <section className="how">
                <h2>Como funciona</h2>
                <div>
                    {passos.map(([Icone, titulo, texto]) => (
                        <article key={titulo}>
                            <span>
                                <Icone size={20} />
                            </span>
                            <div>
                                <h3>{titulo}</h3>
                                <p>{texto}</p>
                            </div>
                        </article>
                    ))}
                </div>
            </section>
        </>
    );
}
