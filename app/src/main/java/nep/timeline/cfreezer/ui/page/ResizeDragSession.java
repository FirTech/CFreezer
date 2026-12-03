package nep.timeline.cfreezer.ui.page;

public final class ResizeDragSession {
    private int startTicks;
    private float tickPx;
    private float accumulated;

    public void start(int ticks, float pixelsPerTick) {
        startTicks = ticks;
        tickPx = pixelsPerTick;
        accumulated = 0;
    }

    public int dragBy(float deltaPx) {
        accumulated += deltaPx;
        int steps = Math.round(accumulated / tickPx);
        return HomeCardLayout.clampTicks(startTicks + steps);
    }

    public void end() {
        accumulated = 0;
    }
}
