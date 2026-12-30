# Sparrow-Scrypt

Sparrow-Scrypt is a desktop wallet for the Scrypt coins: Litecoin, Dogecoin, Pepecoin, Junkcoin, Luckycoin, Bellscoin and Dingocoin, in one app. Each wallet belongs to one coin. It is built on [Sparrow-LTC](https://github.com/sparrow-ltc/sparrow), which is built on [Sparrow Wallet](https://github.com/sparrowwallet/sparrow), and keeps their focus on PSBTs, coin control and transparency.

![A Litecoin testnet wallet in Sparrow-Scrypt, with its Public and Private (MWEB) tabs](docs/images/litecoin-transactions.png)

The [wiki](../../wiki) has a guide to every part of the app.

## Status: beta

Current version: **2.5.7 beta 14** (tag `scrypt-v2.5.7-beta.14`), based on Sparrow Wallet 2.5.7 and the fixes made to it since.

Sparrow-Scrypt is in public testing. Expect bugs. Use test coins where you can and small amounts where you can't, and never put a seed that holds real savings into a beta build.

Every coin is supported on mainnet, through the public servers listed below or your own server.

| Coin | Ticker | Mainnet | Test mode |
| --- | --- | --- | --- |
| Litecoin | LTC | Supported (public Electrum servers) | Public testnet |
| Pepecoin | PEP | Supported (public Esplora server) | Public testnet |
| Junkcoin | JKC | Supported (public Esplora server) | Public testnet |
| Dogecoin | DOGE | Supported (public Electrum servers) | Your own node, or mainnet with small amounts |
| Luckycoin | LKY | Supported (public Esplora server) | Your own node, or mainnet with small amounts |
| Bellscoin | BELLS | Supported (public Esplora server) | Your own node, or mainnet with small amounts |
| Dingocoin | DINGO | Supported (public Electrum servers) | Your own node, or mainnet with small amounts |

## What it adds

- Seven Scrypt coins in one app, with servers set per coin and test mode for every coin.
- Litecoin MWEB: a private wallet next to the public one, one-click moves between them, and Electrum-LTC view-key import and export.
- Litecoin inscriptions: view, protect, send and mint. Litecoin runes: view, protect, mint and etch; please wait with sending them until a later version, because the app's checks before sending are not strict enough yet and runes could be lost. Inscriptions on Dogecoin, Pepecoin, Bellscoin and Junkcoin: view, send and mint (Doginals on Dogecoin, Pepecoin and Junkcoin).
- An inscription check for every wallet output, so that coins it finds to hold an inscription, or runes on Litecoin, are not spent by accident. The check can miss one: keep valuable ones in a wallet of their own. It asks Public (the coin's public indexer), Your own (your ord server) or Built-in (on-chain through your wallet server). Each output's result shows in the UTXOs tab, and the check catches reorgs and inscriptions an indexer missed.
- Token balances are not shown yet, except for runes on Litecoin. Dunes on Dogecoin and junes on Junkcoin are not supported: please keep them in a wallet of their own and do not send from it.
- Seed imports from each coin's own wallet app (MyDoge, Peppool, Dingo, JunkieWally, luckycoinwallet, Nintondo) and from Cake Wallet.
- An encrypted seed backup file (Argon2id and AES-GCM, with its own password).
- LitVM on testnet: zkLTC, ERC-20 tokens, NFTs, token creation and bridges, linked to a Litecoin wallet. LitVM requests go through the app's proxy or Tor, and a send whose outcome is not known yet keeps a notice until it is.
- Your own Electrum and inscription servers can ask for an access key. The app sends a key only over TLS checked against a certificate authority, or to an onion host through Tor.
- An Android companion app, [Sparrow-Scrypt Mobile](https://github.com/scryptofoundation/sparrow-scrypt-mobile), paired by QR, that can also act as an air-gapped signer.

## Screenshots

All taken in test mode with throwaway wallets.

| | |
| --- | --- |
| ![Choosing the coin for a new wallet](docs/images/new-wallet-coin.png) | ![Importing a wallet](docs/images/import-wallet.png) |
| A new wallet: pick the coin | Import from a seed, Cake Wallet, or another wallet |
| ![Sending Litecoin](docs/images/litecoin-send.png) | ![Receiving Litecoin](docs/images/litecoin-receive.png) |
| Send | Receive |
| ![Moving Litecoin into MWEB](docs/images/mweb-move-to-private.png) | ![A Pepecoin wallet](docs/images/pepecoin-transactions.png) |
| Move to Private fills in a send to the wallet's own MWEB address | A Pepecoin wallet on the public testnet |

## Roadmap

What is planned for the desktop app and for [Sparrow-Scrypt Mobile](https://github.com/scryptofoundation/sparrow-scrypt-mobile). Both apps are still beta. There are no dates: a version comes out when its checks are done, and plans can change. What each version brought is on its release page.

**Done since the first beta, which came out in November 2026**

- Installers for Windows and for Debian and Ubuntu, and Mac builds signed and notarized by Apple.
- Inscriptions beyond Litecoin: view, send and mint on Dogecoin, Pepecoin, Bellscoin and Junkcoin. Junkcoin has no public inscription server, so there you need your own server or the built-in check.
- A check that looks for inscriptions, on the desktop and on the phone, so that you do not spend one by accident. It can miss one.
- NFTs on LitVM, for now a test network: what is on it has no real value.
- Phone: Taproot wallets on Litecoin and Bellscoin, and a Collectibles screen for inscriptions.
- Phone: your own server can ask for an access key. That is a password for the server, not a key of your wallet.

**Next**

- Desktop and phone: fixes from the public beta come before new features.
- Desktop: stricter checks before runes, which are tokens on Litecoin, are sent. Until a release page says otherwise, please wait with sending runes. More about them is on the wiki page [Inscriptions](https://github.com/scryptofoundation/sparrow-scrypt/wiki/Inscriptions).
- Desktop: a Tokens tab with balances, and sending tokens.
- Phone: token balances, and a total in US dollars on the wallet list.
- Phone: sending tokens, after the balances.

**Later**

- Phone: watch-only wallets, multisig and hardware wallets, and moving the coins from a paper wallet by scanning its QR code.
- Phone: an iPhone app, and releases in the app stores. Today we have no app in any store: one with our name there is not ours.
- Hardware wallets: checking which device can sign for which coin. So far we checked Litecoin and Dogecoin, with a Trezor emulator and not with a real device.
- Litecoin: the app checks confirmations by itself, with the block headers.
- LitVM's main network, once its official details are published and checked.
- OmniLite, another kind of token on Litecoin, through your own OmniLite node.
- A way for AI agents to read a wallet and prepare a payment that you approve in the app. It will be off unless you turn it on, and it is planned so that the agent never sees keys and never signs.

## Public servers

With Server set to Public Server, each coin connects to one of these. You can point any coin at your own Electrum server, Esplora API or node instead.

| Coin | Mainnet | Testnet |
| --- | --- | --- |
| Litecoin | Electrum: ltc.aftrek.org, electrum-ltc.bysh.me, electrum1.cipig.net, backup.electrum-ltc.org, l.fem.sh, fallacy.fiatfaucet.com, electrum.jhoenicke.de, electrum.jochen-hoenicke.de, electrum.petrkr.net, ltc.rentonisk.com, electrum.ltc.xurious.com | Electrum: electrum-ltc.bysh.me, electrum.ltc.xurious.com |
| Dogecoin | Electrum: doge.electrum1.cipig.net, doge.electrum2.cipig.net, dogecoin.stackwallet.com, doge.aftrek.org | None |
| Dingocoin | Electrum: seed1.dingocoin.com, seed3.dingocoin.com, elecx2.kmsoftware.org | None |
| Pepecoin | Esplora: pepe-mainnet-api.nintondo.io, then peppool.space | Esplora: pepe-testnet-api.nintondo.io |
| Junkcoin | Esplora: junk-api.s3na.xyz, explorer.junk-coin.com (read only, cannot broadcast) | Esplora: jkc-testnet-api.s3na.xyz |
| Luckycoin | Esplora: luckyscan.org | None |
| Bellscoin | Esplora: api.nintondo.io | None |

Inscriptions are read from ordliteverse.com for Litecoin and from Nintondo for Dogecoin, Pepecoin and Bellscoin, or from your own ord server. Junkcoin inscriptions need your own ord-junkcoin server.

## Downloads

Builds are on the [Releases](../../releases) page, with SHA256 checksums. Check the file before you run it.

| System | Installer | Portable |
| --- | --- | --- |
| Windows 10 and 11, x64 | `Sparrow-Scrypt-2.5.7.msi` | `Sparrow-Scrypt-2.5.7.zip` |
| Linux x64 (Debian, Ubuntu) | `sparrowscryptwallet_2.5.7-1_amd64.deb` | `sparrowscryptwallet-2.5.7-x86_64.tar.gz` |
| macOS 11 or later, Apple Silicon | | `Sparrow-Scrypt-2.5.7-macos-aarch64.zip` |
| macOS 11 or later, Intel | | `Sparrow-Scrypt-2.5.7-macos-x86_64.zip` |

- macOS: unzip, move `Sparrow-Scrypt.app` to Applications and open it. The app is signed and notarized by Apple.
- **Updating, on every system:** read the top of the [release page](../../releases) first, all of it, before you close the app or install anything.
- **Windows, for the first time:** run the `.msi` installer, or unzip the portable build and run `Sparrow-Scrypt.exe`. The Windows builds are not code-signed yet: if SmartScreen stops it, check the file's checksum first, then choose More info and Run anyway.
- **Windows, update with the `.msi`:** do not install over the version you have. The part "Windows: read this before you install" on that page tells you how to copy your wallets and remove the earlier version. Uninstalling deletes the folder the program is installed in, with everything in it, also your own files.
- **Windows, update with the `.zip`:** there is nothing to remove. Close the app, make a copy of your wallets folder, and unzip the new version into a new folder of its own.
- **Every system:** check the file's checksum before you run it.
- Linux: install the `.deb` (`sudo apt install ./sparrowscryptwallet_2.5.7-1_amd64.deb`), or extract the portable build and run `Sparrow-Scrypt/bin/sparrow`.

## Building

Clone with the drongo and lark submodules:

`git clone --recursive https://github.com/scryptofoundation/sparrow-scrypt.git`

Building needs Java 25 or higher; the release builds use [Eclipse Temurin](https://adoptium.net/) 25. Build the app with

`./gradlew jpackageImage`

and find it in `build/jpackage/Sparrow-Scrypt`. To run from source instead, use `./sparrow` in the project folder.

`-Pcoin=ltc|doge|pep|lky|bells|dingo` builds a single-coin app (for example Sparrow-DOGE) instead of the multi-coin one.

## Configuration

`./sparrow -h` lists the command line options. The most useful are `--dir` for another home folder and `--network` for `testnet` or `regtest`.

The config file, log and wallets live in:

| Platform | Location |
| --- | --- |
| Windows | `%APPDATA%\Sparrow-Scrypt` |
| macOS and Linux | `~/.sparrow-scrypt` |

Test networks keep their own config and wallets in subfolders.

## Reporting problems

Open an issue in this repository with the coin, the build, your system and what happened. Everybody can read an issue. Leave out seed words, passwords, private keys, wallet files, screenshots, addresses, amounts, transaction ids, names, folder names and the address of a server of your own. Take these out of the error text too. Leave the field for the log empty. Do not write how much you hold or that your seed words are missing.

We never ask for your seed words, a password, a key, a wallet file or access to your computer. Whoever does is a thief.

**Send a private report instead** (Security, then "Report a vulnerability") if coins went to another address, if the app showed something else than it signed, if words or keys became visible, or if a downloaded file does not match its checksum. Leave out words, passwords, keys and wallet files there too.

Our answers come only from the account scryptofoundation, with the word Owner beside the name. Follow no link, no program and no advice there from anybody else.

## License

Sparrow-Scrypt is licensed under the Apache 2 software licence, like Sparrow Wallet and Sparrow-LTC.

## Credit

Sparrow Wallet is by Craig Raw. Sparrow-LTC, the Litecoin port this builds on, is by Hector Chu.
