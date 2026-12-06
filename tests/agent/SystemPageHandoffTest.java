package os.aios.agent;

public final class SystemPageHandoffTest {
    static int checks;
    static void check(boolean value) { checks++; if (!value) throw new AssertionError(checks); }
    public static void main(String[] args) {
        String store="store", installer="installer";
        check(SystemPageHandoff.canMove(10,10,store,store,installer,true,installer));
        check(SystemPageHandoff.canMove(10,10,store,installer,installer,true,installer));
        check(!SystemPageHandoff.canMove(10,0,store,store,installer,true,installer));
        check(!SystemPageHandoff.canMove(10,11,store,installer,installer,true,installer));
        check(!SystemPageHandoff.canMove(-1,-1,store,store,installer,true,installer));
        check(!SystemPageHandoff.canMove(0,0,store,store,installer,true,installer));
        check(!SystemPageHandoff.canMove(10,10,store,"other",installer,true,installer));
        check(!SystemPageHandoff.canMove(10,10,store,installer,"other",true,installer));
        check(!SystemPageHandoff.canMove(10,10,store,installer,installer,false,installer));
        check(!SystemPageHandoff.canMove(10,10,store,"","",true,""));
        check(!SystemPageHandoff.canMove(10,10,"","",installer,true,installer));
        check(SystemPageHandoff.canMove(10,10,store,store,"permission",false,"permission"));
        check(!SystemPageHandoff.canReturn(true,false,false));
        check(!SystemPageHandoff.canReturn(true,true,true));
        check(SystemPageHandoff.canReturn(true,true,false));
        check(!SystemPageHandoff.canReturn(false,true,true));
        check(SystemPageHandoff.canReturn(false,false,false));
        System.out.println("PASS "+checks+" system-page ownership/return checks");
    }
}
