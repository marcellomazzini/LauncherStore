# TV Indoor

Launcher para Android TV, Google TV e TV Box que transforma a TV do seu negócio em mídia indoor: fotos, vídeos, YouTube, notícias, clima, QR codes e Instagram, tudo gerenciado pelo celular no mesmo Wi-Fi. Sem conta: fotos, vídeos e configurações ficam na própria TV. Se quiser, a galeria também vem de uma pasta do Google Drive.

Feito a partir da [Tela de Boas-Vindas](https://github.com/marcellomazzini/Launcher-Airbnb-Booking). Os dois podem ficar instalados na mesma TV (o TV Indoor usa a porta 8090).

**Baixar o APK:** [tv-indoor.apk](https://github.com/marcellomazzini/LauncherStore/releases/download/Atualizado/tv-indoor.apk) ou a página [Releases](https://github.com/marcellomazzini/LauncherStore/releases).

## Instalar e conectar
1. Leve o `tv-indoor.apk` para a TV por pendrive, pelo LocalSend ou pelo app Downloader (cole o link acima).
2. Abra o arquivo e permita instalar de fontes desconhecidas.
3. Abra o **TV Indoor**. Aparecem um QR code e um endereço, como `192.168.0.10:8090`.
4. Com o celular no mesmo Wi-Fi, aponte a câmera ou digite o endereço no navegador. A tela da TV fecha sozinha.
5. Monte a galeria. Tudo é salvo sozinho.
6. Em **Ajustes**, crie um PIN e, se quiser, use o TV Indoor como launcher padrão para abrir junto com a TV.

## O que dá para fazer
- **Galeria:** fotos, vídeos, YouTube e páginas de notícia misturados, com ordem, mostrar/ocultar, tempo por foto, som por vídeo e transição. Sem limite de quantidade: o limite é o espaço da TV.
- **TV na horizontal ou na vertical** (girada para a direita ou para a esquerda). O app gira só as próprias telas; os outros apps abrem deitados.
- **Itens por cima da imagem:** logotipo, clima, dia e hora, notícias, Instagram e QR code, um em cada posição.
- **QR codes** criados sozinhos: Instagram, Site, WhatsApp, Pix (copia e cola), Cardápio, Catálogo, Avaliação no Google e outros. Cada foto ou vídeo escolhe o seu.
- **Tela inicial** com até 6 apps, Wi-Fi e Bluetooth reais.
- **Música ambiente:** rádio online, arquivos MP3, Spotify ou YouTube Music. Vídeos com som ficam mudos enquanto a música toca.
- **Pasta na nuvem:** troque fotos e vídeos de qualquer lugar pelo Google Drive.
- **Outras TVs:** copie a montagem para as TVs do mesmo Wi-Fi.
- **Modo quiosque:** Wi-Fi, configurações e apps só com PIN.
- **Cópia de segurança** e **atualização** pelo painel.

## Pasta na nuvem (Google Drive)
1. Crie uma pasta e compartilhe como **Qualquer pessoa com o link**. Não coloque nada particular nela.
2. Em console.cloud.google.com, crie um projeto, ative a **Google Drive API** e crie uma chave de API restrita a ela.
3. No painel: **Ajustes > Pasta na nuvem**. Cole o link e a chave.

A TV verifica a pasta no intervalo escolhido e segue a ordem do nome dos arquivos. A chave fica só na TV e não volta para o painel. Sem internet, a TV continua com o que já baixou.

## Música em comércio
O Spotify não permite uso em lojas, bares e restaurantes. Tocar música em público também pode exigir pagamento ao ECAD. Para Spotify e YouTube Music, o app deles precisa estar instalado na TV.

## Modo quiosque: trava total
A trava básica funciona em qualquer TV. A total prende a TV no app, mas exige uma TV restaurada de fábrica, sem conta Google, e um comando pelo computador:

```
adb shell dpm set-device-owner br.tvindoor.app/.Admin
```

Para desinstalar depois, use antes **Ajustes > Modo quiosque > Remover a trava total**.

## Controle remoto durante a propaganda
| Tecla | Ação |
|---|---|
| Seta esquerda ou Anterior | Item anterior |
| Seta direita ou Próximo | Próximo item |
| OK ou Play/Pause | Pausa e continua de onde parou |
| Voltar ou Stop | Volta para a tela inicial |

Uma barra com os botões aparece por 3 segundos. No YouTube as teclas funcionam, mas sem a barra.

## Formatos
- A tela se ajusta sozinha a HD, Full HD e 4K. Em TVs que rodam o Android em 4K, as fotos são enviadas em até 3840 pixels.
- Vídeos: prefira MP4 (H.264) em até 1080p. Outros formatos dependem da TV; o que não tocar é pulado.
- YouTube: TV horizontal aceita só vídeos normais; vertical, só Shorts. O YouTube não permite nada por cima do player, então em tela cheia os itens somem até o vídeo acabar. Título, logo ou anúncios do YouTube podem aparecer. Para tela limpa, envie o arquivo do vídeo.

## Recuperar o PIN pelo Telegram (opcional)
1. No Telegram, fale com **@BotFather**, mande `/newbot` e copie o token.
2. Abra o seu bot e mande "oi".
3. Fale com **@userinfobot** para ver o seu Chat ID.
4. No painel: **Ajustes > PIN > Recuperar o PIN pelo Telegram**. Cole os dois e toque em **Salvar e testar**.

Sem Telegram, a saída é limpar os dados do app nas configurações do Android, o que apaga também a galeria.

## Gerar o APK
Cada envio para o ramo `main` gera o APK no GitHub Actions e atualiza a página Releases.

Sem uma chave fixa, cada APK sai com uma assinatura diferente e a TV recusa instalar por cima: é preciso desinstalar, o que apaga a galeria. Salve antes em **Ajustes > Cópia de segurança** e restaure depois. Para atualizar direto, sem esses passos, cadastre em **Settings > Secrets and variables > Actions**: `KEYSTORE_BASE64` (arquivo .p12 em base64), `KEYSTORE_PASSWORD` e `KEY_ALIAS`. Nunca envie a chave para o repositório.

## Serviços e licenças
- Clima: [MET Norway](https://api.met.no/), CC BY 4.0. Leia os [termos de uso](https://docs.api.met.no/doc/TermsOfService). Para distribuir em muitas TVs, eles pedem um servidor intermediário próprio.
- Busca de cidade: © colaboradores do [OpenStreetMap](https://www.openstreetmap.org/copyright), via Nominatim.
- Notícias: RSS da fonte escolhida. Confira se ela permite o uso no seu negócio.
- Fontes: Inter e Bricolage Grotesque (SIL Open Font License, em `app/src/main/assets/fonts`).
- Os ícones de apps são marcas dos respectivos donos.
