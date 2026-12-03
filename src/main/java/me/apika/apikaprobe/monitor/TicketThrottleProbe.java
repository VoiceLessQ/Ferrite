package me.apika.apikaprobe.monitor;

/** Probe: overrides how many player-view chunks vanilla keeps in execution at once (vanilla 4). 0 leaves vanilla alone. */
public final class TicketThrottleProbe {
	private TicketThrottleProbe() {}

	public static volatile int limit = Integer.getInteger("ferrite.ticketThrottle", 0);
}
