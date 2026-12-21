package az.fitnest.order.dto.dashboard;

/** A pricing campaign's id, as payments store it, and the name the admin shows for it. */
public record DashboardCampaignName(String campaignId, String name) {}
