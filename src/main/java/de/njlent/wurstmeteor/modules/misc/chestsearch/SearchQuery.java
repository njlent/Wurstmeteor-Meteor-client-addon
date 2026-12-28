package de.njlent.wurstmeteor.modules.misc.chestsearch;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A search text. All words have to match. "quotes" keep words together, a minus in front excludes something and nbt:
 * searches the item components.
 */
public final class SearchQuery {
    private static final Pattern WORD = Pattern.compile("(-)?(nbt:)?(?:\"([^\"]*)\"?|(\\S+))");
    private static final Pattern LEVEL = Pattern.compile("\\d+|[ivx]+");

    private record Term(String text, boolean excluded, boolean data) {
    }

    private final List<Term> terms;

    private SearchQuery(List<Term> terms) {
        this.terms = terms;
    }

    public static SearchQuery parse(String input) {
        List<Term> terms = new ArrayList<>();
        Matcher matcher = WORD.matcher(normalize(input));
        boolean mayHaveLevel = false;

        while (matcher.find()) {
            boolean quoted = matcher.group(3) != null;
            String text = quoted ? matcher.group(3) : matcher.group(4);
            if (text.isBlank()) continue;

            Term term = new Term(text, matcher.group(1) != null, matcher.group(2) != null);
            // "sharpness 5" is about the level, not about any 5.
            if (mayHaveLevel && !quoted && !term.excluded && !term.data && LEVEL.matcher(text).matches()) {
                Term previous = terms.removeLast();
                terms.add(new Term(previous.text + " " + text, previous.excluded, previous.data));
                mayHaveLevel = false;
                continue;
            }

            terms.add(term);
            mayHaveLevel = !quoted && !term.data;
        }
        return new SearchQuery(terms);
    }

    static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    public boolean isEmpty() {
        return terms.isEmpty();
    }

    /** Whether the container itself matches, for example by its name. */
    boolean matches(SavedContainer container) {
        String text = container.text();
        boolean found = false;
        for (Term term : terms) {
            if (text.contains(term.text) == term.excluded || term.data) return false;
            found |= !term.excluded;
        }
        return found;
    }

    /** Whether a stack matches, not counting its contents. Words may also match the container, as in "nether diamond". */
    boolean matches(SavedStack stack, String containerText) {
        boolean found = false;
        boolean onlyExclusions = true;
        for (Term term : terms) {
            boolean inStack = (term.data ? stack.data() : stack.text()).contains(term.text);
            boolean inContainer = !term.data && containerText.contains(term.text);
            if (term.excluded) {
                if (inStack || inContainer) return false;
                continue;
            }

            if (!inStack && !inContainer) return false;
            onlyExclusions = false;
            found |= inStack;
        }
        return found || onlyExclusions;
    }
}
