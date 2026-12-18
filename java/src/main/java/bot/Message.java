package bot;

/** One turn of the conversation, as Grok's API expects it: role is system, user or assistant. */
public record Message(String role, String content) {}
