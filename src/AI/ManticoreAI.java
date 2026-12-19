package AI;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import CommandingOfficers.Commander;
import CommandingOfficers.CommanderAbility;
import Engine.Army;
import Engine.GameAction;
import Engine.GameActionSet;
import Engine.GamePath;
import Engine.PathCalcParams;
import Engine.UnitActionFactory;
import Engine.XYCoord;
import Engine.Combat.BattleSummary;
import Engine.Combat.CombatContext.CalcType;
import Engine.Combat.CombatEngine;
import Terrain.GameMap;
import Terrain.MapLocation;
import Terrain.TerrainType;
import Units.Unit;
import Units.UnitModel;
import Units.WeaponModel;

/** A self-contained action-value planner focused on favorable trades and territory. */
public class ManticoreAI implements AIController
{
  private static class Instantiator implements AIMaker
  {
    @Override
    public AIController create(Army army) { return new ManticoreAI(army); }
    @Override
    public String getName() { return "Manticore"; }
    @Override
    public String getDescription()
    {
      return "Re-scores legal actions for favorable combat trades, safe territory capture, and adaptive counters.";
    }
  }

  public static final AIMaker info = new Instantiator();
  private static final double ACTION_EPSILON = 0.01;
  private final Army myArmy;
  private boolean shouldLog = false;
  private boolean checkedBuyPower;
  private boolean checkedEndPower;
  private int turnNumber;
  private CapPhaseAnalyzer capPhase;

  public ManticoreAI(Army army)
  {
    myArmy = army;
  }

  @Override
  public AIMaker getAIInfo() { return info; }

  @Override
  public void setLogging(boolean value) { shouldLog = value; }

  @Override
  public void initTurn(GameMap gameMap)
  {
    ++turnNumber;
    checkedBuyPower = false;
    checkedEndPower = false;
    capPhase = new CapPhaseAnalyzer(gameMap, myArmy);
  }

  @Override
  public void endTurn() {}

  @Override
  public GameAction getNextAction(GameMap gameMap)
  {
    CommanderAbility kickoff = AIUtils.queueCromulentAbility(null, myArmy, CommanderAbility.PHASE_TURN_START);
    if( null != kickoff )
    {
      GameAction action = new GameAction.AbilityAction(kickoff);
      log("Ability " + action);
      return action;
    }

    Map<UnitModel, Map<XYCoord, Integer>> threatMap = buildThreatMap(gameMap);
    GameAction bestAction = null;
    double bestScore = ACTION_EPSILON;
    String bestReason = "";

    for( Unit unit : myArmy.getUnits() )
    {
      if( unit.isTurnOver || !gameMap.isLocationValid(unit.x, unit.y) )
        continue;

      PathCalcParams params = new PathCalcParams(unit, gameMap);
      params.includeOccupiedSpaces = false;
      for( PathCalcParams.SearchNode destination : params.findAllPaths() )
      {
        GamePath path = destination.getMyPath();
        boolean moved = !destination.equals(new XYCoord(unit));
        for( GameActionSet actionSet : unit.getPossibleActions(gameMap, path) )
        {
          for( GameAction action : actionSet.getGameActions() )
          {
            double score = 0;
            String reason = "";
            if( action.getType() == UnitActionFactory.ATTACK )
            {
              score = scoreAttack(unit, action, gameMap);
              reason = "attack trade";
            }
            else if( action.getType() == UnitActionFactory.CAPTURE )
            {
              score = scoreCapture(action, gameMap);
              reason = "capture";
            }
            else if( action.getType() == UnitActionFactory.WAIT )
            {
              score = moved ? scoreMovement(unit, action, gameMap) : scoreGarrison(unit);
              reason = moved ? "position" : "HQ guard";
            }

            if( score > ACTION_EPSILON )
            {
              double threatCost = expectedThreatCost(unit, action.getMoveLocation(), threatMap);
              score -= Math.min(threatCost * 0.85, unit.getCost() * 1.25);
              if( score > bestScore )
              {
                bestScore = score;
                bestAction = action;
                bestReason = reason;
              }
            }
          }
        }
      }

      if( !isHQGuard(unit) && unit.hasActionType(UnitActionFactory.CAPTURE) )
      {
        GameAction capturePlan = capPhase.getCapAction(gameMap, unit);
        if( null != capturePlan )
        {
          double score = capturePlan.getType() == UnitActionFactory.CAPTURE
              ? scoreCapture(capturePlan, gameMap) : 850;
          score -= Math.min(expectedThreatCost(unit, capturePlan.getMoveLocation(), threatMap) * 0.85,
              unit.getCost() * 1.25);
          if( score > bestScore )
          {
            bestScore = score;
            bestAction = capturePlan;
            bestReason = capturePlan.getType() == UnitActionFactory.CAPTURE ? "capture chain" : "capture route";
          }
        }
      }
    }

    if( null != bestAction )
    {
      log(String.format("Turn %d %.1f %s: %s", turnNumber, bestScore, bestReason, bestAction));
      return bestAction;
    }

    if( !checkedBuyPower )
    {
      checkedBuyPower = true;
      CommanderAbility ability = AIUtils.queueCromulentAbility(null, myArmy, CommanderAbility.PHASE_BUY);
      if( null != ability )
        return new GameAction.AbilityAction(ability);
    }

    GameAction production = chooseProduction(gameMap);
    if( null != production )
    {
      log(String.format("Turn %d production: %s", turnNumber, production));
      return production;
    }

    if( !checkedEndPower )
    {
      checkedEndPower = true;
      CommanderAbility ability = AIUtils.queueCromulentAbility(null, myArmy, CommanderAbility.PHASE_TURN_END);
      if( null != ability )
        return new GameAction.AbilityAction(ability);
    }
    return null;
  }

  private Map<UnitModel, Map<XYCoord, Integer>> buildThreatMap(GameMap gameMap)
  {
    Map<UnitModel, Map<XYCoord, Integer>> threatMap = new HashMap<UnitModel, Map<XYCoord, Integer>>();
    Set<UnitModel> friendlyModels = new HashSet<UnitModel>();
    for( Unit friendly : myArmy.getUnits() )
      friendlyModels.add(friendly.model);

    for( int x = 0; x < gameMap.mapWidth; ++x )
      for( int y = 0; y < gameMap.mapHeight; ++y )
      {
        Unit enemy = gameMap.getLocation(x, y).getResident();
        if( null == enemy || !myArmy.isEnemy(enemy.CO) )
          continue;
        for( UnitModel model : friendlyModels )
        {
          if( !enemy.canTarget(model) )
            continue;
          Map<XYCoord, Integer> threats = AICombatUtils.findThreatPower(gameMap, enemy, model);
          Map<XYCoord, Integer> modelThreats = threatMap.get(model);
          if( null == modelThreats )
          {
            modelThreats = new HashMap<XYCoord, Integer>();
            threatMap.put(model, modelThreats);
          }
          for( XYCoord coord : threats.keySet() )
          {
            int current = modelThreats.containsKey(coord) ? modelThreats.get(coord) : 0;
            modelThreats.put(coord, Math.min(100, current + threats.get(coord)));
          }
        }
      }
    return threatMap;
  }

  private double expectedThreatCost(Unit unit, XYCoord coord, Map<UnitModel, Map<XYCoord, Integer>> threatMap)
  {
    Map<XYCoord, Integer> threats = threatMap.get(unit.model);
    if( null == threats || null == coord )
      return 0;
    Integer damage = threats.get(coord);
    if( null == damage )
      return 0;
    return unit.getCost() * damage / 100.0;
  }

  private double scoreAttack(Unit attacker, GameAction action, GameMap gameMap)
  {
    MapLocation targetLocation = gameMap.getLocation(action.getTargetLocation());
    Unit defender = targetLocation.getResident();
    if( null == defender )
      return 0;

    BattleSummary battle = CombatEngine.simulateBattleResults(attacker, defender, gameMap,
        action.getMoveLocation(), CalcType.PESSIMISTIC);
    double damageFunds = defender.getCost() * battle.defender.getHPDamage() / 10.0;
    double receivedFunds = attacker.getCost() * battle.attacker.getHPDamage() / 10.0;
    double score = damageFunds * 1.15 - receivedFunds * 1.35;
    if( battle.defender.after.getHealth() <= 0 )
      score += defender.getCost() * 0.35 + 500;
    if( battle.attacker.after.getHealth() <= 0 )
      score -= attacker.getCost() * 0.4 + 500;
    int hqDistance = distanceToNearestHQ(new XYCoord(defender), myArmy.HQLocations);
    if( hqDistance <= 8 )
      score += (9 - hqDistance) * 1800;
    return score;
  }

  private double scoreCapture(GameAction action, GameMap gameMap)
  {
    MapLocation location = gameMap.getLocation(action.getMoveLocation());
    if( !myArmy.isEnemy(location.getOwner()) )
      return 0;
    TerrainType terrain = location.getEnvironment().terrainType;
    double value = terrain == TerrainType.HEADQUARTERS ? 12000 : terrain == TerrainType.FACTORY ? 2000 : 700;
    value += location.isProfitable() ? 300 : 0;
    Unit actor = action.getActor();
    if( null != actor && actor.getCaptureProgress() > 0 )
      value += 500;
    return value;
  }

  private double scoreMovement(Unit unit, GameAction action, GameMap gameMap)
  {
    XYCoord from = new XYCoord(unit);
    XYCoord to = action.getMoveLocation();
    if( null == to || from.equals(to) )
      return 0;

    double bestValue = 0;
    boolean isHQGuard = isHQGuard(unit);
    int nearbyDefenders = countHQDefenders(unit);
    if( !isHQGuard )
    {
      for( int x = 0; x < gameMap.mapWidth; ++x )
        for( int y = 0; y < gameMap.mapHeight; ++y )
        {
          Unit enemy = gameMap.getLocation(x, y).getResident();
          if( null == enemy || !myArmy.isEnemy(enemy.CO) )
            continue;
          int oldDistance = from.getDistance(new XYCoord(enemy));
          int newDistance = to.getDistance(new XYCoord(enemy));
          double targetValue = unit.canTarget(enemy.model) ? 35 : 15;
          bestValue = Math.max(bestValue, (oldDistance - newDistance) * targetValue);
        }
    }

    for( int x = 0; x < gameMap.mapWidth; ++x )
      for( int y = 0; y < gameMap.mapHeight; ++y )
      {
        Unit enemy = gameMap.getLocation(x, y).getResident();
        if( null == enemy || !myArmy.isEnemy(enemy.CO) )
          continue;
        int hqDistance = distanceToNearestHQ(new XYCoord(enemy), myArmy.HQLocations);
        if( hqDistance > 8 )
          continue;
        if( isHQGuard && hqDistance > 2 )
          continue;
        int oldDistance = from.getDistance(new XYCoord(enemy));
        int newDistance = to.getDistance(new XYCoord(enemy));
        double urgency = (9 - hqDistance) * 800.0;
        bestValue = Math.max(bestValue, (oldDistance - newDistance) * urgency);
      }

    if( !isHQGuard && nearbyDefenders < 3 && distanceToNearestHQ(from, myArmy.HQLocations) > 3 )
    {
      int oldHQDistance = distanceToNearestHQ(from, myArmy.HQLocations);
      int newHQDistance = distanceToNearestHQ(to, myArmy.HQLocations);
      if( oldHQDistance > 2 )
        bestValue = Math.max(bestValue, (oldHQDistance - newHQDistance) * 650 + 350);
    }

    return bestValue;
  }

  private boolean isHQGuard(Unit unit)
  {
    return distanceToNearestHQ(new XYCoord(unit), myArmy.HQLocations) == 0;
  }

  private double scoreGarrison(Unit unit)
  {
    if( distanceToNearestHQ(new XYCoord(unit), myArmy.HQLocations) > 3 || countHQDefenders(unit) >= 3 )
      return 0;
    return distanceToNearestHQ(new XYCoord(unit), myArmy.HQLocations) == 0 ? 2400 : 1800;
  }

  private int countHQDefenders(Unit excludedUnit)
  {
    int defenders = 0;
    for( Unit other : myArmy.getUnits() )
      if( other != excludedUnit && distanceToNearestHQ(new XYCoord(other), myArmy.HQLocations) <= 4 )
        ++defenders;
    return defenders;
  }

  private int distanceToNearestHQ(XYCoord location, ArrayList<XYCoord> hqLocations)
  {
    int distance = Integer.MAX_VALUE;
    for( XYCoord hq : hqLocations )
      distance = Math.min(distance, location.getDistance(hq));
    return distance;
  }

  private GameAction chooseProduction(GameMap gameMap)
  {
    if( myArmy.getUnits().size() >= myArmy.gameRules.unitCap )
      return null;

    ArrayList<Unit> enemyUnits = new ArrayList<Unit>();
    for( int x = 0; x < gameMap.mapWidth; ++x )
      for( int y = 0; y < gameMap.mapHeight; ++y )
      {
        Unit unit = gameMap.getLocation(x, y).getResident();
        if( null != unit && myArmy.isEnemy(unit.CO) )
          enemyUnits.add(unit);
      }

    GameAction bestAction = null;
    double bestValue = -1;
    for( XYCoord coord : myArmy.getOwnedProperties() )
    {
      MapLocation site = gameMap.getLocation(coord);
      if( null != site.getResident() || null == site.getOwner() || site.getOwner().army != myArmy )
        continue;
      Commander buyer = site.getOwner();
      for( UnitModel model : buyer.getShoppingList(site) )
      {
        int cost = buyer.getBuyCost(model, coord);
        if( cost > myArmy.money )
          continue;
        double value = evaluateProduction(model, cost, enemyUnits);
        if( value > bestValue )
        {
          bestValue = value;
          bestAction = new GameAction.UnitProductionAction(buyer, model, coord);
        }
      }
    }
    if( null != bestAction )
      log(String.format("Turn %d production choice score %.2f: %s", turnNumber, bestValue, bestAction));
    return bestAction;
  }

  private double evaluateProduction(UnitModel model, int cost, ArrayList<Unit> enemyUnits)
  {
    int repeatedModelCount = 0;
    int captureUnits = 0;
    for( Unit owned : myArmy.getUnits() )
    {
      if( owned.model == model )
        ++repeatedModelCount;
      if( owned.model.baseActions.contains(UnitActionFactory.CAPTURE) )
        ++captureUnits;
    }

    double value = 0.2;
    if( model.baseActions.contains(UnitActionFactory.CAPTURE) )
      value += captureUnits < 2 ? (cost <= 1500 ? 6.0 : 1.0) : captureUnits < 4 ? 0.5 : 0.1;

    for( Unit enemy : enemyUnits )
    {
      int damage = 0;
      for( WeaponModel weapon : model.weapons )
        damage = Math.max(damage, weapon.getDamage(enemy.model));
      int friendlyCounters = 0;
      for( Unit owned : myArmy.getUnits() )
        if( owned.canTarget(enemy.model) )
          ++friendlyCounters;
      double scarcity = 1.0 / (1.0 + friendlyCounters * 0.5);
      double strategicTargetValue = 0.5 + enemy.getCost() / 6000.0;
      value += damage * strategicTargetValue * scarcity / 100.0;
    }
    double modelSaturation = 1.0 + repeatedModelCount * 0.8;
    double affordability = 1.0 - Math.min(0.35, cost / 50000.0);
    return value * affordability / modelSaturation;
  }

  private void log(String message)
  {
    if( shouldLog )
      System.out.println("[Manticore] " + message);
  }
}