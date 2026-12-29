import React, { useState, useRef } from 'react';
import { Upload, LoaderCircle } from 'lucide-react';

export default function AreaDeEnvio({ zip = false, stage: etapa, select: selecionar }) {
    const entradaOriginal = useRef(null);
    const [isSobreArea, setSobreArea] = useState(false);
    const [aviso, avisar] = useState('');
    const formatos = zip ? ['ZIP'] : ['JSON', 'XML', 'TXT'];

    function escolherArquivos(arquivos) {
        setSobreArea(false);
        if (etapa || !arquivos?.length) {
            return;
        }
        if (arquivos.length !== 1) {
            avisar('Selecione um arquivo por vez ou reúna os arquivos em um ZIP.');
            return;
        }

        const arquivo = arquivos[0];

        if (!formatos.includes(arquivo.name.split('.').pop().toUpperCase())) {
            avisar(
                zip
                    ? 'Use um arquivo .zip nesta aba.'
                    : 'Use JSON, XML ou TXT. Para enviar um ZIP, selecione a aba Pacote ZIP.'
            );

            return;
        }

        avisar('');
        selecionar(arquivo);
    }

    return (
        <>
            <div
                className={'drop-area' + (isSobreArea ? ' hovering' : '')}
                onDragOver={evento => {
                    evento.preventDefault();
                    setSobreArea(true);
                }}
                onDragLeave={evento => {
                    if (!evento.currentTarget.contains(evento.relatedTarget)) {
                        setSobreArea(false);
                    }
                }}
                onDrop={evento => {
                    evento.preventDefault();
                    escolherArquivos(evento.dataTransfer.files);
                }}
            >
                <img src="/files.svg" alt="" width="164" height="112" draggable="false" />
                <h2>
                    {isSobreArea
                        ? 'Solte para processar'
                        : zip
                          ? 'Arraste seu pacote ZIP aqui'
                          : 'Arraste seu arquivo aqui'}
                </h2>
                <p>{zip ? 'Envie arquivos relacionados em um único pacote.' : 'Formatos aceitos: JSON, XML e TXT'}</p>
                <input
                    type="file"
                    ref={entradaOriginal}
                    hidden
                    disabled={!!etapa}
                    accept={formatos.map(formatoAceito => '.' + formatoAceito.toLowerCase()).join(',')}
                    aria-label={zip ? 'Escolher ZIP' : 'Escolher arquivo'}
                    onChange={evento => {
                        escolherArquivos(evento.target.files);
                        evento.target.value = '';
                    }}
                />
                <button className="pick" disabled={!!etapa} onClick={() => entradaOriginal.current.click()}>
                    {etapa ? <LoaderCircle className="spin" size={18} /> : <Upload size={18} />}
                    {etapa ? 'Processando…' : zip ? 'Selecionar ZIP' : 'Selecionar arquivo'}
                </button>
            </div>
            {aviso && (
                <p role="alert" className="error">
                    {aviso}
                </p>
            )}
        </>
    );
}
