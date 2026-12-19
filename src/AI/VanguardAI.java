package AI;

import Engine.Army;

/** JakeMan's counter-aware planner with a low-cost-first unit planning order. */
public class VanguardAI extends JakeMan
{
  private static class Instantiator extends JakeMan.instantiator
  {
    @Override
    public AIController create(Army army)
    {
      return new VanguardAI(army, this);
    }

    @Override
    public String getName()
    {
      return "Vanguard";
    }

    @Override
    public String getDescription()
    {
      return "Uses JakeMan's counter-aware tactics, considering lower-cost units first when plans compete.";
    }
  }

  public static final AIMaker info = new Instantiator();

  public VanguardAI(Army army, instantiator info)
  {
    super(army, info);
    unitOrderSetter = new AIUtils.UnitCostComparator(true);
  }
}