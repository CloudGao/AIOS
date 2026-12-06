package os.aios.agent;

/** A small explicit vocabulary, never a whole dictionary or automatic transcript rewriting. */
final class SpeechWords {
    static String normalize(String input){
        if(input.length()>8192)throw new IllegalArgumentException("words_capacity");
        java.util.LinkedHashSet<String> words=new java.util.LinkedHashSet<>();
        for(String line:input.split("\\R")){
            String word=java.text.Normalizer.normalize(line.trim(),java.text.Normalizer.Form.NFC);
            if(word.isEmpty())continue;
            if(word.codePointCount(0,word.length())>64||word.indexOf('<')>=0||word.indexOf('>')>=0||word.codePoints().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT))throw new IllegalArgumentException("word_invalid");
            words.add(word);
        }
        String result=String.join("\n",words);
        if(words.size()>64||result.length()>2048)throw new IllegalArgumentException("words_capacity");
        return result;
    }
}
