package bot;

import java.util.List;

/** Anything that can answer a conversation piece by piece (Grok, or a fake in tests). */
public interface ReplySource {
    Chunks stream(List<Message> messages);
}
