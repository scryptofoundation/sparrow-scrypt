package com.sparrowwallet.sparrow.keystoreimport;

import com.sparrowwallet.drongo.policy.PolicyType;
import com.sparrowwallet.sparrow.control.CardImportPane;
import com.sparrowwallet.sparrow.control.FileKeystoreImportPane;
import com.sparrowwallet.sparrow.control.TitledDescriptionPane;
import com.sparrowwallet.sparrow.io.*;
import com.sparrowwallet.sparrow.io.ckcard.Satschip;
import com.sparrowwallet.sparrow.io.ckcard.Tapsigner;
import com.sparrowwallet.sparrow.io.keycard.Keycard;
import com.sparrowwallet.sparrow.io.satochip.Satochip;
import javafx.fxml.FXML;
import javafx.scene.control.Accordion;
import javafx.scene.control.Label;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class HwAirgappedController extends KeystoreImportDetailController {
    private static final Logger log = LoggerFactory.getLogger(HwAirgappedController.class);

    @FXML
    private Accordion importAccordion;

    @FXML
    private Label note;

    public void initializeView() {
        List<KeystoreFileImport> fileImporters = Collections.emptyList();
        if(getMasterController().getWallet().getPolicyType().equals(PolicyType.SINGLE_HD) || getMasterController().getWallet().getPolicyType().equals(PolicyType.SINGLE_SP)) {
            fileImporters = List.of(new ColdcardSinglesig(), new CoboVaultSinglesig(), new Jade(), new KeystoneSinglesig(), new PassportSinglesig(), new SeedSigner(), new GordianSeedTool(), new SpecterDIY(), new Krux(), new AirGapVault(), new KeycardShellSinglesig(), new Cupcake(), new EraSinglesig(), new SparrowMobile());
        } else if(getMasterController().getWallet().getPolicyType().equals(PolicyType.MULTI_HD)) {
            fileImporters = List.of(new Bip129(), new ColdcardMultisig(), new CoboVaultMultisig(), new JadeMultisig(), new KeystoneMultisig(), new PassportMultisig(), new SeedSigner(), new GordianSeedTool(), new SpecterDIY(), new Krux(), new KeycardShellMultisig());
        }

        boolean devicesCanSign = Hwi.canSignOnDevice(getMasterController().getWallet());
        fileImporters = signable(fileImporters, devicesCanSign);
        note.setText(devicesCanSign ? "" : Hwi.LUCKYCOIN_AIRGAPPED_NOTE);
        note.setVisible(!devicesCanSign);
        note.setManaged(!devicesCanSign);

        for(KeystoreFileImport importer : fileImporters) {
            if(!importer.isDeprecated() || Config.get().isShowDeprecatedImportExport()) {
                FileKeystoreImportPane importPane = new FileKeystoreImportPane(getMasterController().getWallet(), importer, getMasterController().getRequiredDerivation());
                if(getMasterController().getRequiredModel() == null || getMasterController().getRequiredModel() == importer.getWalletModel()) {
                    importAccordion.getPanes().add(importPane);
                }
            }
        }

        List<KeystoreCardImport> cardImporters = List.of(new Tapsigner(), new Satochip(), new Satschip(), new Keycard());
        for(KeystoreCardImport importer : cardImporters) {
            if(!importer.isDeprecated() || Config.get().isShowDeprecatedImportExport()) {
                CardImportPane importPane = new CardImportPane(getMasterController().getWallet(), importer, getMasterController().getDefaultDerivation(), getMasterController().getRequiredDerivation());
                if(getMasterController().getRequiredModel() == null || getMasterController().getRequiredModel() == importer.getWalletModel()) {
                    importAccordion.getPanes().add(importPane);
                }
            }
        }

        importAccordion.getPanes().sort(Comparator.comparing(o -> ((TitledDescriptionPane) o).getTitle()));
    }

    /**
     * The air-gapped signers offered to a wallet. Where hardware wallets cannot sign for its chain (see Hwi.canSignOnDevice) only Sparrow-Scrypt
     * Mobile is left, which signs by the chain's own rule. Smart cards sign a hash this app works out, and are listed apart from these.
     */
    static List<KeystoreFileImport> signable(List<KeystoreFileImport> importers, boolean devicesCanSign) {
        return devicesCanSign ? importers : importers.stream().filter(importer -> importer instanceof SparrowMobile).toList();
    }
}
