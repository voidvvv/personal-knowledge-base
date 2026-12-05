package com.zhaokx.personalkb.document.domain;

/**
 * 存储读写失败（7.3 STORAGE_ERROR）。
 */
public class StorageException extends RuntimeException {

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }

    public StorageException(String message) {
        super(message);
    }
}
