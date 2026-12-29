import React, { useState, useRef } from 'react';
import { ShieldCheck, Layers, FlaskConical, PanelLeft, ChevronRight, BookOpen, X, Menu, Monitor } from 'lucide-react';

const paginas = {
    sanitize: [
        ShieldCheck,
        'Sanitizar arquivos',
        'Substitua dados pessoais por valores fictícios em arquivos de teste.'
    ],
    scenario: [Layers, 'Gerar cenários', 'Configure a sequência de movimentos ou carregue uma massa existente.'],
    fuzz: [FlaskConical, 'Fuzzing', 'Teste variações do cenário e analise os resultados da validação estática.']
};

function Ondas() {
    return (
        <svg className="waves" viewBox="0 0 232 205" aria-hidden="true">
            <defs>
                <linearGradient id="wave">
                    <stop stopColor="#426cff" />
                    <stop offset="1" stopColor="#28c8fa" />
                </linearGradient>
            </defs>
            {Array.from({ length: 26 }, (_, indiceItem) => (
                <path
                    key={indiceItem}
                    fill="none"
                    stroke="url(#wave)"
                    opacity={0.18 + indiceItem * 0.012}
                    strokeWidth=".8"
                    d={`M-10 ${172 - indiceItem * 4} C70 ${180 - indiceItem * 5},135 ${-75 + indiceItem * 13},250 ${50 + indiceItem * 4}`}
                />
            ))}
        </svg>
    );
}

function Guia({ guide: guia }) {
    return (
        <dialog
            className="guide"
            ref={guia}
            aria-labelledby="guide-name"
            onClick={evento => {
                if (evento.target === guia.current) {
                    guia.current.close();
                }
            }}
        >
            <div>
                <div className="guide-title">
                    <h2 id="guide-name">Guia de uso</h2>
                    <button aria-label="Fechar guia" onClick={() => guia.current.close()}>
                        <X size={20} />
                    </button>
                </div>
                <h3>Sanitizar arquivos</h3>
                <p>
                    Envie um JSON, XML ou TXT. Para manter as substituições consistentes entre arquivos, reúna-os em um
                    único ZIP. Para arquivos individuais com mais de um layout, selecione o correspondente à origem. Em
                    um ZIP, layouts ambíguos bloqueiam a exportação.
                </p>
                <p>
                    O download começa após o processamento. Uma entrada sem tratamento bloqueia o ZIP. A sanitização é
                    seletiva. Revise os avisos, os dados preservados e os nomes dos arquivos antes de compartilhar.
                </p>
                <h3>Gerar cenários</h3>
                <p>
                    Escolha o produto e configure os movimentos em ordem. Use a mesma semente, data e versão do catálogo
                    para reproduzir um cenário. Confira a validação antes de baixar o pacote.
                </p>
                <h3>Fuzzing</h3>
                <p>
                    Escolha as mutações e o limite de casos para testar variações da jornada. A validação estática não
                    garante o aceite da seguradora.
                </p>
            </div>
        </dialog>
    );
}

export default function EstruturaDoLaboratorio({ tab: aba, navigate: navegar, children: conteudoFilho }) {
    const [isRecolhido, setMenuRecolhido] = useState(false);
    const [isMenuAberto, setMenuAberto] = useState(false);
    const guia = useRef(null);
    const [, titulo, subtitulo] = paginas[aba];

    return (
        <div
            className={'lab' + (isRecolhido ? ' narrow' : '') + (isMenuAberto ? ' expanded' : '')}
            onKeyDown={evento => {
                if (evento.key === 'Escape') {
                    setMenuAberto(false);
                }
            }}
        >
            {isMenuAberto && (
                <button className="scrim" onClick={() => setMenuAberto(false)} aria-label="Fechar navegação" />
            )}
            <aside className="rail" id="navigation">
                <div className="wordmark">
                    <img src="/speedy.svg" width="34" height="34" alt="" />
                    <span>
                        Speedy <b>DataLab</b>
                    </span>
                    <button className="close-menu" aria-label="Fechar menu" onClick={() => setMenuAberto(false)}>
                        <X size={17} />
                    </button>
                </div>
                <div className="rail-title">Ferramentas</div>
                <nav aria-label="Ferramentas">
                    {Object.entries(paginas).map(([id, [Icone, rotulo]]) => (
                        <button
                            key={id}
                            title={rotulo}
                            aria-label={rotulo}
                            aria-current={aba === id ? 'page' : undefined}
                            onClick={() => {
                                navegar(id);
                                setMenuAberto(false);
                                window.scrollTo(0, 0);
                            }}
                        >
                            <Icone size={19} />
                            <span>{rotulo}</span>
                        </button>
                    ))}
                </nav>
                <div className="rail-base">
                    <Ondas />
                    <div className="machine" title="Ambiente local">
                        <Monitor size={19} />
                        <span>Ambiente local</span>
                        <i />
                    </div>
                </div>
            </aside>
            <div className="stage">
                <div className="topline">
                    <button
                        className="rail-toggle"
                        aria-label={isRecolhido ? 'Expandir menu' : 'Recolher menu'}
                        aria-expanded={!isRecolhido}
                        aria-controls="navigation"
                        onClick={() => setMenuRecolhido(!isRecolhido)}
                    >
                        <PanelLeft size={19} />
                    </button>
                    <button
                        className="open-menu"
                        aria-label="Abrir menu"
                        aria-expanded={isMenuAberto}
                        aria-controls="navigation"
                        onClick={() => setMenuAberto(true)}
                    >
                        <Menu size={21} />
                    </button>
                    <span className="crumb">AutoCompara</span>
                    <ChevronRight className="trail" size={15} />
                    <strong>{titulo}</strong>
                    <button className="help" onClick={() => guia.current.showModal()}>
                        <BookOpen size={17} />
                        Guia de uso
                    </button>
                </div>
                <main className={'lab-main ' + aba}>
                    <header>
                        <h1>{titulo}</h1>
                        <p>{subtitulo}</p>
                    </header>
                    {conteudoFilho}
                </main>
            </div>
            <Guia guide={guia} />
        </div>
    );
}
