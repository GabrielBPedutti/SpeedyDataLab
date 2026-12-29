import React, { useState } from 'react';
import { decodeArtifact as decodificarArtefato } from './artifactEncoding';

export default function MassaCarregada({
    files: arquivos,
    filesOnly: isSomenteArquivos,
    onNew: aoCriar,
    busy: isProcessando
}) {
    const [indice, setIndice] = useState(0);
    const arquivo = arquivos[indice] || arquivos[0];

    if (!arquivo) {
        return null;
    }

    function baixar() {
        const bytes = Uint8Array.from(atob(arquivo.contentBase64), caractere => caractere.charCodeAt(0));
        const url = URL.createObjectURL(new Blob([bytes], { type: 'application/octet-stream' }));
        const link = document.createElement('a');

        link.href = url;
        link.download = arquivo.name.replace(/.*[/\\]/, '');
        link.click();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
    }

    return (
        <section className="loaded-mass">
            <div className="section-title">
                <h2>
                    Arquivos da massa <span className="count">{arquivos.length}</span>
                </h2>
                {isSomenteArquivos && (
                    <button disabled={isProcessando} className="secondary" onClick={aoCriar}>
                        Novo cenário
                    </button>
                )}
            </div>
            <label>
                Arquivo
                <select
                    aria-label="Arquivo da massa"
                    value={Math.min(indice, arquivos.length - 1)}
                    onChange={evento => setIndice(Number(evento.target.value))}
                >
                    {arquivos.map((item, indiceItem) => (
                        <option key={indiceItem} value={indiceItem}>
                            {item.name}
                        </option>
                    ))}
                </select>
            </label>
            <p className="file-label">
                {arquivo.format} · {arquivo.encoding}{' '}
                {arquivo.contract || arquivo.layout ? '· ' + (arquivo.contract || arquivo.layout) : ''}
            </p>
            <details open={isSomenteArquivos}>
                <summary>Prévia do arquivo</summary>
                <pre className="preview">{decodificarArtefato(arquivo).slice(0, 16000)}</pre>
            </details>
            <button className="secondary" disabled={isProcessando} onClick={baixar}>
                Baixar arquivo
            </button>
        </section>
    );
}
