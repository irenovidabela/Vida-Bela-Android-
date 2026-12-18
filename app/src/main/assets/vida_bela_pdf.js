// Intercepta somente o botão de download da folha de entrega do Vida Bela.
(function () {
    'use strict';
    var host = location.hostname;
    if (location.protocol !== 'https:' ||
        !(host === 'script.google.com' ||
          host === 'script.googleusercontent.com' ||
          host.endsWith('-script.googleusercontent.com') ||
          host.endsWith('.script.googleusercontent.com')) ||
        !window.VidaBelaPdf) {
        return;
    }

    var preparando = false;

    document.addEventListener('click', async function (event) {
        var alvo = event.target;
        var link = alvo && alvo.closest && alvo.closest('a#abrirPdfEntregaChaves');

        if (!event.isTrusted || !link || !link.hasAttribute('download') ||
            !link.href.startsWith('blob:')) {
            return;
        }

        event.preventDefault();
        if (preparando) return;
        preparando = true;

        try {
            var nome = link.download || 'Entrega de chaves.pdf';
            var resposta = await fetch(link.href);
            if (!resposta.ok) throw new Error('Arquivo indisponível.');
            var pdf = await resposta.blob();
            if (pdf.type !== 'application/pdf' || pdf.size === 0 ||
                pdf.size > 10 * 1024 * 1024) {
                throw new Error('PDF inválido ou maior que 10 MB.');
            }

            var dataUrl = await new Promise(function (resolve, reject) {
                var leitor = new FileReader();
                leitor.onload = function () { resolve(leitor.result); };
                leitor.onerror = function () { reject(new Error('Não foi possível ler o PDF.')); };
                leitor.readAsDataURL(pdf);
            });

            window.VidaBelaPdf.postMessage(JSON.stringify({
                nome: nome,
                base64: dataUrl.substring(dataUrl.indexOf(',') + 1)
            }));
        } catch (erro) {
            alert('Não foi possível preparar o PDF: ' + erro.message);
        } finally {
            preparando = false;
        }
    }, true);
})();
