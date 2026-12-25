package com.sparrowwallet.sparrow.io;

import com.sparrowwallet.drongo.crypto.AsymmetricKeyDeriver;
import com.sparrowwallet.drongo.crypto.ECKey;
import com.sparrowwallet.drongo.wallet.Wallet;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;

public interface Persistence {
    WalletAndKey loadWallet(Storage storage) throws IOException, StorageException;
    WalletAndKey loadWallet(Storage storage, CharSequence password) throws IOException, StorageException;
    WalletAndKey loadWallet(Storage storage, CharSequence password, ECKey alreadyDerivedKey) throws IOException, StorageException;
    File storeWallet(Storage storage, Wallet wallet) throws IOException, StorageException;
    File storeWallet(Storage storage, Wallet wallet, ECKey encryptionPubKey) throws IOException, StorageException;
    void updateWallet(Storage storage, Wallet wallet) throws IOException, StorageException;
    void updateWallet(Storage storage, Wallet wallet, ECKey encryptionPubKey) throws IOException, StorageException;
    /** Writes the wallet's pending mints and returns only once they are on disk. */
    default void savePendingMints(Storage storage, Wallet wallet) throws StorageException {
        throw new StorageException("This wallet file cannot hold pending mints");
    }
    default void saveInscriptionChecks(Storage storage, Wallet wallet) throws StorageException {
        throw new StorageException("This wallet file cannot hold inscription checks");
    }
    boolean isPersisted(Storage storage, Wallet wallet);
    ECKey getEncryptionKey(CharSequence password) throws IOException, StorageException;
    AsymmetricKeyDeriver getKeyDeriver();
    void setKeyDeriver(AsymmetricKeyDeriver keyDeriver);
    PersistenceType getType();
    boolean isEncrypted(File walletFile) throws IOException;
    String getWalletId(Storage storage, Wallet wallet);
    String getWalletName(File walletFile, Wallet wallet);
    void copyWallet(File walletFile, OutputStream outputStream) throws IOException;
    //Whether this program holds the same wallet file open more than once. Asked before a password change locks anything in memory.
    default boolean isWalletFileOpenElsewhere(Storage storage) {
        return false;
    }
    boolean isClosed();
    void close();
}
