package com.kenshidroid.xserver;

public interface XLock extends AutoCloseable {
    @Override
    void close();
}
