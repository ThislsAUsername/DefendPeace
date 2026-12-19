package AI;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.ByteArrayOutputStream;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

import CommandingOfficers.Commander;
import CommandingOfficers.CommanderInfo;
import CommandingOfficers.CommanderLibrary.NotACO;
import Engine.Army;
import Engine.GameAction;
import Engine.GameAction.EndTurnAction;
import Engine.GameInstance;
import Engine.GameScenario;
import Engine.GameScenario.FogMode;
import Engine.GameScenario.TagMode;
import Engine.GameEvents.GameEvent;
import Engine.GameEvents.GameEventListener;
import Engine.GameEvents.GameEventQueue;
import Terrain.Environment.Weathers;
import Terrain.MapInfo;
import Terrain.MapLibrary;
import Terrain.MapMaster;
import Units.Unit;
import UI.UIUtils;

public class FightClub
{
  private static final String[] DEFAULT_AGENTS = { "ISAI", "Muriel", "JakeMan", "Wally", "Vanguard" };

  public static void main(String[] args)
  {
    TournamentConfig config = parseArgs(args);
    if( config.showHelp )
    {
      printUsage();
      return;
    }

    List<MapInfo> maps = selectMaps(config.mapNames);
    List<AIMaker> ais = selectAIs(config.agentNames);
    if( ais.size() < 2 )
      throw new IllegalArgumentException("FightClub needs at least two agents.");
    if( null != config.focusAI && !containsAI(ais, config.focusAI) )
      throw new IllegalArgumentException("The focal AI must also be included in --agents.");

    Map<AIMaker, TournamentRecord> standings = new LinkedHashMap<AIMaker, TournamentRecord>();
    for( AIMaker ai : ais )
      standings.put(ai, new TournamentRecord());

    System.out.printf("FightClub: %d League maps, %d games per matchup%n", maps.size(), config.games);
    for( MapInfo map : maps )
    {
      if( map.getNumPlayers() != 2 )
      {
        System.out.printf("Skipping %s: expected a 2-player map, found %d players%n", map.mapName, map.getNumPlayers());
        continue;
      }
      for( int left = 0; left < ais.size(); ++left )
      {
        for( int right = left + 1; right < ais.size(); ++right )
        {
          if( null != config.focusAI
              && !ais.get(left).getName().equalsIgnoreCase(config.focusAI)
              && !ais.get(right).getName().equalsIgnoreCase(config.focusAI) )
            continue;
          List<CommanderInfo> cos = new ArrayList<CommanderInfo>();
          cos.add(NotACO.getInfo());
          cos.add(NotACO.getInfo());
          List<AIMaker> matchup = new ArrayList<AIMaker>();
          matchup.add(ais.get(left));
          matchup.add(ais.get(right));
          GameSet set = new GameSet(new GameSetParams(map, config.games, cos, matchup));
          set.params.traceAI = config.traceAI;
          GameSetResults result = set.run(System.out);
          standings.get(ais.get(left)).record(result.leftWins, result.rightWins, result.draws);
          standings.get(ais.get(right)).record(result.rightWins, result.leftWins, result.draws);
        }
      }
    }

    System.out.println("\nTournament standings (W-L-D, score rate):");
    for( AIMaker ai : ais )
      System.out.printf("  %-12s %s%n", ai.getName(), standings.get(ai));
    System.out.println("FightClub complete.");
  }

  private static class TournamentConfig
  {
    int games = 2;
    boolean showHelp = false;
    String focusAI;
    String traceAI;
    List<String> mapNames = new ArrayList<String>();
    List<String> agentNames = new ArrayList<String>();
  }

  private static TournamentConfig parseArgs(String[] args)
  {
    TournamentConfig config = new TournamentConfig();
    for( int i = 0; i < args.length; ++i )
    {
      if( "--help".equals(args[i]) || "-h".equals(args[i]) )
        config.showHelp = true;
      else if( "--games".equals(args[i]) && i + 1 < args.length )
        config.games = Integer.parseInt(args[++i]);
      else if( "--maps".equals(args[i]) && i + 1 < args.length )
        config.mapNames = splitNames(args[++i]);
      else if( "--agents".equals(args[i]) && i + 1 < args.length )
        config.agentNames = splitNames(args[++i]);
      else if( "--focus".equals(args[i]) && i + 1 < args.length )
        config.focusAI = args[++i].trim();
      else if( "--trace".equals(args[i]) && i + 1 < args.length )
        config.traceAI = args[++i].trim();
      else
        throw new IllegalArgumentException("Unknown or incomplete FightClub option: " + args[i]);
    }
    if( config.games < 1 )
      throw new IllegalArgumentException("--games must be at least 1.");
    if( config.agentNames.isEmpty() )
      for( String name : DEFAULT_AGENTS )
        config.agentNames.add(name);
    return config;
  }

  private static List<String> splitNames(String csv)
  {
    List<String> names = new ArrayList<String>();
    for( String name : csv.split(",") )
      if( !name.trim().isEmpty() )
        names.add(name.trim());
    return names;
  }

  private static List<MapInfo> selectMaps(List<String> requestedNames)
  {
    List<MapInfo> maps = new ArrayList<MapInfo>();
    for( MapInfo map : MapLibrary.getMapList() )
    {
      boolean inLeague = "League".equals(map.dirPath) || map.dirPath.startsWith("League/");
      if( !inLeague )
        continue;
      if( requestedNames.isEmpty() || containsIgnoreCase(requestedNames, map.mapName) )
        maps.add(map);
    }
    for( String requested : requestedNames )
      if( !containsMap(maps, requested) )
        throw new IllegalArgumentException("No League map named '" + requested + "'.");
    return maps;
  }

  private static List<AIMaker> selectAIs(List<String> requestedNames)
  {
    List<AIMaker> selected = new ArrayList<AIMaker>();
    for( String requested : requestedNames )
    {
      AIMaker match = null;
      for( AIMaker ai : AILibrary.getAIList() )
        if( ai.getName().equalsIgnoreCase(requested) )
          match = ai;
      if( null == match )
        throw new IllegalArgumentException("No AI named '" + requested + "'.");
      selected.add(match);
    }
    return selected;
  }

  private static boolean containsIgnoreCase(List<String> names, String name)
  {
    for( String candidate : names )
      if( candidate.equalsIgnoreCase(name) )
        return true;
    return false;
  }

  private static boolean containsMap(List<MapInfo> maps, String name)
  {
    for( MapInfo map : maps )
      if( map.mapName.equalsIgnoreCase(name) )
        return true;
    return false;
  }

  private static boolean containsAI(List<AIMaker> ais, String name)
  {
    for( AIMaker ai : ais )
      if( ai.getName().equalsIgnoreCase(name) )
        return true;
    return false;
  }

  private static void printUsage()
  {
    System.out.println("Usage: AI.FightClub [--games N] [--maps map1,map2] [--agents ai1,ai2,...] [--focus ai] [--trace ai]");
    System.out.println("Defaults: all 2-player League maps, 2 games per matchup, ISAI/Muriel/JakeMan/Wally/Vanguard.");
  }

  static class ContestantInfo
  {
    AIMaker myAi;
    CommanderInfo myCo;
    ContestantInfo(CommanderInfo co, AIMaker ai)
    {
      myCo = co;
      myAi = ai;
    }
  }

  static class GameSetResults
  {
    String mapName;
    AIMaker leftAI, rightAI;
    int leftWins, rightWins, draws, totalTurns;

    public GameSetResults(String mapName, List<ContestantInfo> contestants)
    {
      this.mapName = mapName;
      leftAI = contestants.get(0).myAi;
      rightAI = contestants.get(1).myAi;
    }

    public void record(GameSet.GameResults result, Map<Integer, ContestantInfo> teamMapping)
    {
      totalTurns += result.numTurns;
      if( result.winningTeam < 0 )
        ++draws;
      else if( teamMapping.get(result.winningTeam).myAi == leftAI )
        ++leftWins;
      else if( teamMapping.get(result.winningTeam).myAi == rightAI )
        ++rightWins;
    }

    @Override
    public String toString()
    {
      int games = leftWins + rightWins + draws;
      double averageTurns = games == 0 ? 0 : (double) totalTurns / games;
      return String.format("%-32s %-12s %d-%d-%d %-12s (avg %.1f turns)%n",
          mapName, leftAI.getName(), leftWins, rightWins, draws, rightAI.getName(), averageTurns);
    }
  }

  static class TournamentRecord
  {
    int wins, losses, draws;

    void record(int won, int lost, int tied)
    {
      wins += won;
      losses += lost;
      draws += tied;
    }

    @Override
    public String toString()
    {
      int games = wins + losses + draws;
      double scoreRate = games == 0 ? 0 : (wins + draws * 0.5) * 100.0 / games;
      return String.format("%d-%d-%d, %.1f%% (%d games)", wins, losses, draws, scoreRate, games);
    }
  }

  static class GameSetParams
  {
    // Primary settings; must be provided via the constructor.
    MapInfo mapInfo;
    int numGames = 3;
    List<CommanderInfo> COs;
    List<AIMaker> AIs;

    // Additional settings to mess with. Optional to provide, but public so defaults can be overridden.
    boolean isFogOn = false;
    Weathers defaultWeather = Weathers.CLEAR;
    String traceAI;

    public GameSetParams(MapInfo map, int nGames, List<CommanderInfo> cos, List<AIMaker> ais)
    {
      mapInfo = map;
      numGames = nGames;
      COs = cos;
      AIs = ais;
    }
  }

  static class GameSet
  {
    GameSetParams params;

    public GameSet(GameSetParams gameSetParams)
    {
      params = gameSetParams;
    }

    public GameSetResults run(PrintStream defaultOut)
    {
      PrintStream quietOut = new PrintStream(new OutputStream(){
        @Override
        public void write(int b) throws IOException{}
      });
      ByteArrayOutputStream traceBytes = new ByteArrayOutputStream();
      PrintStream traceOut = new PrintStream(traceBytes);
      System.setOut(null == params.traceAI ? quietOut : traceOut);
      try
      {
        MapInfo mi = params.mapInfo;
        List<ContestantInfo> contestants = new ArrayList<ContestantInfo>();
        for( int cc = 0; cc < params.COs.size(); cc++)
          contestants.add(new ContestantInfo(params.COs.get(cc), params.AIs.get(cc)));
        GameSetResults results = new GameSetResults(mi.mapName, contestants);

        for( int gameIndex = 0; gameIndex < params.numGames; ++gameIndex )
        {
          boolean simulCounters = false;
          GameScenario scenario = new GameScenario(mi.getValidUnitModelSchemes()[0],
              GameScenario.DEFAULT_INCOME, GameScenario.DEFAULT_STARTING_FUNDS, GameScenario.DEFAULT_UNIT_CAP, FogMode.OFF_DOR, TagMode.OFF, simulCounters);

          HashMap<Integer, ContestantInfo> teamMapping = new HashMap<Integer, ContestantInfo>();
          List<Army> combatants = new ArrayList<Army>();
          for( int seat = 0; seat < 2; ++seat )
          {
            int contestantIndex = (seat + gameIndex) % contestants.size();
            ContestantInfo cInfo = contestants.get(contestantIndex);
            Commander com = cInfo.myCo.create(scenario.rules);
            com.myColor = UIUtils.getCOColors()[seat];
            com.faction = UIUtils.getFactions()[seat];
            Army army = new Army(scenario, com);
            army.team = seat;
            AIController controller = cInfo.myAi.create(army);
            controller.setLogging(null != params.traceAI && cInfo.myAi.getName().equalsIgnoreCase(params.traceAI));
            army.setAIController(controller);
            combatants.add(army);
            teamMapping.put(seat, cInfo);
          }

          final Army[] combatantArray = combatants.toArray(new Army[0]);
          MapMaster map = new MapMaster(combatantArray, mi);
          GameInstance newGame = map.initOK()
              ? new GameInstance(scenario, combatantArray, map, params.defaultWeather, simulCounters)
              : null;

          if( null == newGame )
            throw new IllegalStateException("Could not initialize map " + mi.mapName);
          GameResults gameResults = runGame(newGame, defaultOut);
          results.record(gameResults, teamMapping);
          defaultOut.printf("  Game %d: %s%n", gameIndex + 1, gameResults);
          if( null != params.traceAI )
            printTrace(traceBytes, defaultOut);
        }

        defaultOut.println("Series: " + results);
        return results;
      }
      finally
      {
        System.setOut(defaultOut);
        traceOut.close();
        quietOut.close();
      }
    }

    private void printTrace(ByteArrayOutputStream traceBytes, PrintStream out)
    {
      String[] lines = traceBytes.toString().split("\\r?\\n");
      for( String line : lines )
        if( line.contains("[Manticore]") || line.contains("WARNING! AI Action") )
          out.println("    " + line);
      traceBytes.reset();
    }

    public static class GameResults
    {
      public static enum EndCondition{
        UNKNOWN,
        CONQUEST,
        TURN_LIMIT
      }

      List<Army> winners, contestants;
      int winningTeam;
      int numTurns;
      EndCondition endReason;
      Long totalGameTimeNanos;
      HashMap<Army, Long> stopwatches;

      public GameResults(List<Army> victors, List<Army> players, int nTurns, EndCondition reason,
          Long gameRunTime, HashMap<Army, Long> playerRunTimes)
      {
        winners = victors;
        contestants = players;
        winningTeam = winners.size() == 1 ? winners.get(0).team : -1;
        numTurns = nTurns;
        endReason = reason;
        totalGameTimeNanos = gameRunTime;
        stopwatches = playerRunTimes;
      }

      @Override
      public String toString()
      {
        StringBuffer sb = new StringBuffer();
        double ns2s = 1./1000000000;
        DecimalFormat df = new DecimalFormat("#.##");

        if( winningTeam < 0 )
          sb.append("    Draw by ").append(endReason).append(" after ").append(numTurns).append(" turns.\n");
        else
          sb.append("    Team ").append(winningTeam).append(" wins by ").append(endReason).append(" after ").append(numTurns).append(" turns.\n");
        sb
          .append("    Game took ").append(df.format(totalGameTimeNanos * ns2s)).append(" seconds").append('\n');
        double totalThinkTimeNanos = 0;
        for( Long thinkTime : stopwatches.values() )
        {
          totalThinkTimeNanos += thinkTime;
        }
        String thinkPct = df.format(totalGameTimeNanos == 0 ? 0 : 100*(totalThinkTimeNanos / totalGameTimeNanos));
        String thinkTime = df.format(totalThinkTimeNanos * ns2s);
        sb.append("    Thinking comprised ").append(thinkPct).append("% (").append(thinkTime).append("s) of the run time\n");
        for( Army co : contestants )
        {
          String coPct = df.format(totalThinkTimeNanos == 0 ? 0 : 100 * (stopwatches.get(co) / totalThinkTimeNanos));
          String coTime = df.format(stopwatches.get(co) * ns2s);
          sb.append("      ").append(co.getControllerName()).append(" (").append(co.cos[0].coInfo.name).append("): ")
            .append("Used ").append(coPct).append("% (").append(coTime).append("s) of the thinking time; ")
            .append(co.getUnits().size()).append(" units, ").append(getArmyValue(co)).append(" unit value, ")
            .append(co.money).append(" funds, ").append(co.getOwnedProperties().size()).append(" properties.\n");
        }

        return sb.toString();
      }

      private int getArmyValue(Army army)
      {
        int value = 0;
        for( Unit unit : army.getUnits() )
          value += unit.getCost() * unit.getHealth() / 100;
        return value;
      }
    }

    /**
     * @return The winning team
     */
    public GameResults runGame(GameInstance game, PrintStream defaultOut)
    {
      long gameRunTimeNanos = System.nanoTime();
      HashMap<Army, Long> stopwatches = new HashMap<>();
      for( Army co : game.armies )
      {
        stopwatches.put(co, 0L);
      }
      GameResults.EndCondition endReason = GameResults.EndCondition.UNKNOWN;

      boolean isGameOver = false;
      while (!isGameOver)
      {
        startNextTurn(game, defaultOut);

        GameEventQueue actionEvents = new GameEventQueue();
        boolean endAITurn = false;
        long thinkTimeNanos = 0;
        while (!endAITurn && !isGameOver)
        {
          long thinkStartNanos = System.nanoTime();
          GameAction aiAction = game.activeArmy.getNextAIAction(game.gameMap);
          thinkTimeNanos += System.nanoTime() - thinkStartNanos;
          if( aiAction != null )
          {
            if( !executeGameAction(aiAction, actionEvents, game, defaultOut) )
            {
              // If aiAction fails to execute, the AI's turn is over. We don't want
              // to waste time getting more actions if it can't build them properly.
              defaultOut.println("WARNING! AI Action " + aiAction.toString() + " Failed to execute!");
              endAITurn = true;
            }
          }
          else
          {
            endAITurn = true;
          }
          if( endAITurn )
            executeGameAction(new EndTurnAction(game.activeArmy, game.getCurrentTurn()),
                actionEvents, game, defaultOut);

          while (!isGameOver && !actionEvents.isEmpty())
          {
            executeEvent(actionEvents.poll(), actionEvents, game, defaultOut);
          }

          // If we are done animating the last action, check to see if the game is over.
          // Count the number of COs that are left.
          int activeNum = 0;
          for( int i = 0; i < game.armies.length; ++i )
          {
            if( !game.armies[i].isDefeated )
            {
              activeNum++;
            }
          }

          // If fewer than two COs yet survive, the game is over.
          if( activeNum < 2 )
          {
            isGameOver = true;
            endReason = GameResults.EndCondition.CONQUEST;
          }
        }
        stopwatches.put(game.activeArmy, stopwatches.get(game.activeArmy) + thinkTimeNanos);

        // Avoid awarding a forced win when the armies are tied at the evaluation limit.
        if(game.getCurrentTurn() > Math.max(game.gameMap.mapWidth, game.gameMap.mapHeight))
        {
          int firstCount = game.armies[0].getUnits().size();
          int secondCount = game.armies[1].getUnits().size();
          if(firstCount > secondCount)
          {
            game.armies[1].isDefeated = true;
            isGameOver = true;
            endReason = GameResults.EndCondition.TURN_LIMIT;
          }
          else if(secondCount > firstCount)
          {
            game.armies[0].isDefeated = true;
            isGameOver = true;
            endReason = GameResults.EndCondition.TURN_LIMIT;
          }
          else
          {
            isGameOver = true;
            endReason = GameResults.EndCondition.TURN_LIMIT;
          }
        }
      }

      gameRunTimeNanos = System.nanoTime() - gameRunTimeNanos;

      ArrayList<Army> winners = new ArrayList<>();
      for( int i = 0; i < game.armies.length; ++i )
      {
        if( !game.armies[i].isDefeated )
          winners.add(game.armies[i]);
      }
      return new GameResults(winners, Arrays.asList(game.armies), game.getCurrentTurn(), endReason, gameRunTimeNanos, stopwatches);
    }

    /**
     * Execute the provided action and evaluate any aftermath.
     */
    private boolean executeGameAction(GameAction action, GameEventQueue eventQueue, GameInstance game, PrintStream defaultOut)
    {
      boolean actionOK = false; // Not sure if it's a well-formed action yet.
      if( null != action )
      {
        // Compile the GameAction to its component events.
        GameEventQueue events = action.getEvents(game.gameMap);

        if( events.size() > 0 )
        {
          actionOK = true; // Invalid actions don't produce events.
          eventQueue.addAll(events);
        }
      }
      else
      {
        defaultOut.println("WARNING! Attempting to execute null GameAction.");
      }
      return actionOK;
    }

    private void startNextTurn(GameInstance game, PrintStream defaultOut)
    {
      // Tell the game a turn has changed. This will update the active CO.
      GameEventQueue turnEvents = new GameEventQueue();
      boolean turnOK = game.turn(turnEvents);
      if( !turnOK )
      {
        defaultOut.println("WARNING: Turn init failed for some reason");
      }

      while (!turnEvents.isEmpty())
      {
        executeEvent(turnEvents.pop(), turnEvents, game, defaultOut);
      }

//      defaultOut.println("Started turn " + game.getCurrentTurn() + " for CO " + game.activeCO.coInfo.name);
//      defaultOut.println(new COStateInfo(game.activeCO.myView, game.activeCO).getFullStatus());
    }

    public void executeEvent(GameEvent event, GameEventQueue eventQueue, GameInstance game, PrintStream defaultOut)
    {
      if( null != event )
      {
        event.performEvent(game.gameMap);

        // Now that the event has been completed, let the world know.
        eventQueue.addAll(GameEventListener.publishEvent(event, game));
      }
    }
  } // ~GameSet

}
