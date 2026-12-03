package local.aventura;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** World-local arena ledger checked in three completely separate JVMs. */
public final class RgsPersistenceProbe {
    private static final UUID ROOT=UUID.fromString("00000000-0000-0000-0000-000000000031");
    private static final UUID OTHER=UUID.fromString("00000000-0000-0000-0000-000000000032");
    private static final UUID TRAINER=UUID.fromString("00000000-0000-0000-0000-000000000033");
    private static final UUID PLAYER=UUID.fromString("00000000-0000-0000-0000-000000000034");
    private static RgsArenaStore.ArenaRef ref(UUID root,int x){return new RgsArenaStore.ArenaRef(root,"league.lorelei","minecraft:the_end",x,80,100,0,1,-1,0);}
    public static void main(String[] args)throws IOException{
        Path file=Path.of(args[1]).resolve("rgs-arenas-v1.json");var store=new RgsArenaStore(file);
        switch(args[0]){
            case "write"->{
                store.spawn(ref(ROOT,100),TRAINER,PLAYER,true);
                store.finished(TRAINER);
                store.spawn(ref(OTHER,900),UUID.randomUUID(),PLAYER,false);
                require(store.get(ROOT).initialConsumed() && !store.get(OTHER).initialConsumed(),"Separate instances shared initial state");
            }
            case "reopen"->{
                var saved=store.get(ROOT);require(saved!=null && saved.initialConsumed() && TRAINER.equals(saved.trainer()),"Restart lost trainer/initial state");
                require(saved.arena().equals(ref(ROOT,100)) && saved.completed(),"Restart lost arena rotation/dimension/completion");
                store.removed(UUID.randomUUID());require(TRAINER.equals(store.get(ROOT).trainer()),"Unrelated absence/removal unlocked arena");
                boolean refused=false;try{store.spawn(ref(ROOT,101),UUID.randomUUID(),PLAYER,true);}catch(IOException expected){refused=true;}
                require(refused && TRAINER.equals(store.get(ROOT).trainer()),"Moved marker reset identity");
                store.removed(TRAINER);require(store.get(ROOT).initialConsumed() && store.get(ROOT).trainer()==null,"Retiring trainer reset progress");
            }
            case "closed"->{
                require(store.get(ROOT).initialConsumed() && store.get(ROOT).trainer()==null,"Final restart reset initial state");
                Path corrupt=file.resolveSibling("corrupt-rgs.json");Files.writeString(corrupt,"{\"schema\":99,\"arenas\":[]}");
                boolean refused=false;try{new RgsArenaStore(corrupt);}catch(IOException expected){refused=true;}
                require(refused,"Corrupt schema was reset silently");
                Path blocker=file.resolveSibling("not-a-directory-rgs");Files.writeString(blocker,"block");
                var broken=new RgsArenaStore(blocker.resolve("rgs.json"));refused=false;
                try{broken.spawn(ref(ROOT,100),TRAINER,PLAYER,true);}catch(IOException expected){refused=true;}
                require(refused && broken.get(ROOT)==null,"Failed write committed in memory");
            }
            default->throw new IllegalArgumentException(args[0]);
        }
        System.out.println("[RGS restart probe] "+args[0]+" passed in JVM "+ProcessHandle.current().pid());
    }
    private static void require(boolean v,String message){if(!v)throw new AssertionError(message);}
}
