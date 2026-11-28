package dev.riffcraft.api.event;

import dev.riffcraft.RiffCraft;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * 加载器无关的极简事件：按注册顺序同步调用监听器。注册线程安全；
 * 监听器抛异常只记日志，不影响后面的监听器，更不会拖垮服务器 tick。
 */
public final class EventHolder<E> {
    private final List<Consumer<E>> listeners = new CopyOnWriteArrayList<>();

    EventHolder() {}

    /** 注册监听（模组初始化阶段调用；NeoForge 和 Fabric 一样）。 */
    public void register(Consumer<E> listener) {
        listeners.add(java.util.Objects.requireNonNull(listener));
    }

    public void unregister(Consumer<E> listener) {
        listeners.remove(listener);
    }

    /** 内部：由 RiffCraft 发出事件，附属模组不要调用。 */
    public void post(E event) {
        for (Consumer<E> l : listeners) {
            try {
                l.accept(event);
            } catch (Throwable t) {
                RiffCraft.LOG.error("RiffCraft event listener failed", t);
            }
        }
    }
}
