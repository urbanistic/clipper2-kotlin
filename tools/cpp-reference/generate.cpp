// Writes inputs and the exact results of C++ Clipper2 as text. See Dockerfile.
//
// A case is a block of "key value" lines that starts with "case" and ends with an empty line. Paths are written as
// [x,y x,y][x,y ...], and a polytree as its top level nodes, each [x,y x,y[child][child]]. A long polytree is written as
// its length and its FNV-1a hash, since its paths are in the same case already.

#include <cinttypes>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <functional>
#include <random>
#include <string>
#include "clipper2/clipper.h"
#include "ClipFileLoad.h"

using namespace Clipper2Lib;

static const char* const clipNames[] = { "None", "Intersection", "Union", "Difference", "Xor" };
static const char* const fillNames[] = { "EvenOdd", "NonZero", "Positive", "Negative" };
static const char* const joinNames[] = { "Square", "Bevel", "Round", "Miter" };
static const char* const endNames[] = { "Polygon", "Joined", "Butt", "Square", "Round" };
static const char* const pipNames[] = { "IsOn", "IsInside", "IsOutside" };

static std::string Text(int64_t v) { return std::to_string(v); }
static std::string Text(double v)
{
  char buffer[40];
  std::snprintf(buffer, sizeof buffer, "%.17g", v);
  return buffer;
}
template <typename T> std::string Points(const Path<T>& path)
{
  std::string s;
  for (const auto& pt : path) s += (s.empty() ? "" : " ") + Text(pt.x) + "," + Text(pt.y);
  return s;
}
template <typename T> std::string Text(const Path<T>& path) { return "[" + Points(path) + "]"; }
template <typename T> std::string Text(const Paths<T>& paths)
{
  std::string s;
  for (const auto& path : paths) s += Text(path);
  return s;
}
template <typename T> std::string Text(const Rect<T>& r)
{
  return Text(r.left) + "," + Text(r.top) + " " + Text(r.right) + "," + Text(r.bottom);
}
template <typename Node> std::string TreeText(const Node& node)
{
  std::string s;
  for (const auto& child : node) s += "[" + Points(child->Polygon()) + TreeText(*child) + "]";
  return s;
}

static std::string Shorten(const std::string& text)
{
  if (text.size() <= 2000) return text;
  uint64_t hash = 0xcbf29ce484222325;
  for (const char c : text) hash = (hash ^ static_cast<unsigned char>(c)) * 0x100000001b3;
  return "#" + std::to_string(text.size()) + " " + std::to_string(static_cast<int64_t>(hash));
}

class Output
{
  std::ofstream file;
  int count = 0;
public:
  explicit Output(const std::string& name) : file(name, std::ios::binary) {}
  ~Output()
  {
    file.close();
    if (!file) std::exit(1);
  }
  void Case(const std::string& title)
  {
    if (count++) file << "\n";
    file << "case " << count << " " << title << "\n";
  }
  void Put(const std::string& key, const std::string& value) { file << key << " " << value << "\n"; }
};

// The raw numbers of this engine are the same with every standard library, those of the distributions are not.
static std::mt19937_64 engine;
static int64_t Rnd(int64_t lo, int64_t hi)
{
  return lo + static_cast<int64_t>(engine() % (static_cast<uint64_t>(hi - lo) + 1));
}

struct Family
{
  const char* name;
  std::function<Path64()> path;
};

static Path64 RandomPath(int64_t lo, int64_t hi)
{
  Path64 path(static_cast<size_t>(Rnd(3, 8)));
  for (auto& pt : path) pt = Point64(Rnd(lo, hi), Rnd(lo, hi));
  return path;
}
static Path64 RandomRect()
{
  const int64_t l = Rnd(0, 8), t = Rnd(0, 8), r = l + Rnd(1, 6), b = t + Rnd(1, 6);
  Path64 path = { Point64(l, t), Point64(r, t), Point64(r, b), Point64(l, b) };
  if (Rnd(0, 3) == 0) std::reverse(path.begin(), path.end());
  return path;
}
static Path64 RandomWalk()
{
  Path64 path = { Point64(Rnd(-10, 20), Rnd(-10, 20)) };
  for (int64_t i = Rnd(0, 20); i > 0; --i)
    path.emplace_back(path.back().x + Rnd(-5, 5), path.back().y + Rnd(-5, 5));
  return path;
}
static const std::vector<Family> families = {
  { "grid", [] { return RandomPath(0, 10); } },
  { "rects", RandomRect },
  { "walk", RandomWalk },
  { "small", [] { return RandomPath(0, 100); } },
  { "medium", [] { return RandomPath(-10000, 10000); } },
  { "large", [] { return RandomPath(-2000000000, 2000000000); } },
  { "huge", [] { return RandomPath(-1000000000000000, 1000000000000000); } },
  { "limit", [] { return RandomPath(-MAX_COORD, MAX_COORD); } },
};
static Paths64 RandomPaths(const Family& family, int64_t min, int64_t max)
{
  Paths64 paths(static_cast<size_t>(Rnd(min, max)));
  for (auto& path : paths) path = family.path();
  return paths;
}

static void PutBoolean(Output& out, ClipType ct, FillRule fr, const Paths64& subject, const Paths64& open,
  const Paths64& clip, bool preserveCollinear, bool reverse)
{
  Clipper64 c;
  c.PreserveCollinear(preserveCollinear);
  c.ReverseSolution(reverse);
  c.AddSubject(subject);
  c.AddOpenSubject(open);
  c.AddClip(clip);
  Paths64 closedOut, openOut, treeOpenOut;
  PolyTree64 tree;
  const bool ok = c.Execute(ct, fr, closedOut, openOut);
  const bool treeOk = c.Execute(ct, fr, tree, treeOpenOut);
  if (!ok || !treeOk || Text(openOut) != Text(treeOpenOut)) std::exit(2);
  out.Put("closedOut", Text(closedOut));
  out.Put("openOut", Text(openOut));
  out.Put("tree", Shorten(TreeText(tree)));
}

static void Booleans(const std::string& dir)
{
  Output out(dir + "/boolean.txt");
  engine.seed(1);
  for (const auto& family : families)
    for (int ct = 1; ct <= 4; ++ct)
      for (int fr = 0; fr < 4; ++fr)
        for (int i = 0; i < 3; ++i)
        {
          const Paths64 subject = RandomPaths(family, 1, 4), open = RandomPaths(family, 0, 2),
            clip = RandomPaths(family, 0, 3);
          const bool preserveCollinear = i != 1, reverse = i == 2;
          out.Case(std::string(family.name) + " " + clipNames[ct] + " " + fillNames[fr]);
          out.Put("clipType", clipNames[ct]);
          out.Put("fillRule", fillNames[fr]);
          out.Put("preserveCollinear", preserveCollinear ? "true" : "false");
          out.Put("reverseSolution", reverse ? "true" : "false");
          out.Put("subject", Text(subject));
          out.Put("open", Text(open));
          out.Put("clip", Text(clip));
          PutBoolean(out, static_cast<ClipType>(ct), static_cast<FillRule>(fr), subject, open, clip,
            preserveCollinear, reverse);
        }
}

// The inputs are the test files of upstream, which are in the resources as well.
static void Files(const std::string& tests, const std::string& dir)
{
  Output out(dir + "/files.txt");
  for (const std::string name : { "Lines", "Polygons", "PolytreeHoleOwner", "PolytreeHoleOwner2" })
  {
    std::ifstream source(tests + "/" + name + ".txt");
    if (!source.good()) std::exit(3);
    for (int num = 1;; ++num)
    {
      Paths64 subject, open, clip;
      int64_t area, count;
      ClipType ct = ClipType::NoClip;
      FillRule fr = FillRule::EvenOdd;
      if (!LoadTestNum(source, num, subject, open, clip, area, count, ct, fr)) break;
      out.Case(name + " " + std::to_string(num));
      out.Put("file", name + ".txt");
      out.Put("number", std::to_string(num));
      // to notice when a file is read differently
      out.Put("clipType", clipNames[static_cast<int>(ct)]);
      out.Put("fillRule", fillNames[static_cast<int>(fr)]);
      size_t points = 0;
      for (const Paths64* paths : { &subject, &open, &clip })
        for (const auto& path : *paths) points += path.size();
      out.Put("points", std::to_string(points));
      PutBoolean(out, ct, fr, subject, open, clip, true, false);
      if (name[1] == 'o' && name.size() > 8) break; // the polytree files hold one case
    }
  }
}

struct OffsetGroup
{
  Paths64 paths;
  int join, end;
};

static void PutOffset(Output& out, const std::string& title, const std::vector<OffsetGroup>& groups, double delta,
  double miterLimit, double arcTolerance, bool preserveCollinear, bool reverse)
{
  out.Case(title);
  out.Put("delta", Text(delta));
  out.Put("miterLimit", Text(miterLimit));
  out.Put("arcTolerance", Text(arcTolerance));
  out.Put("preserveCollinear", preserveCollinear ? "true" : "false");
  out.Put("reverseSolution", reverse ? "true" : "false");
  ClipperOffset co(miterLimit, arcTolerance, preserveCollinear, reverse);
  for (size_t i = 0; i < groups.size(); ++i)
  {
    const auto& group = groups[i];
    co.AddPaths(group.paths, static_cast<JoinType>(group.join), static_cast<EndType>(group.end));
    out.Put("group" + std::to_string(i), std::string(joinNames[group.join]) + " " + endNames[group.end] + " " +
      Text(group.paths));
  }
  Paths64 solution;
  PolyTree64 tree;
  co.Execute(delta, solution);
  co.Execute(delta, tree);
  if (co.ErrorCode()) std::exit(4);
  out.Put("solution", Text(solution));
  out.Put("tree", TreeText(tree));
}

// A square or, for the spatial indexes, a polygon of many points, all nested around a few centres in either orientation.
static Path64 NestedPath()
{
  const int64_t x = Rnd(0, 2) * 300, y = Rnd(0, 1) * 300, r = Rnd(1, 14) * 10;
  Path64 path = { Point64(x - r, y - r), Point64(x + r, y - r), Point64(x + r, y + r), Point64(x - r, y + r) };
  if (Rnd(0, 7) == 0) path = Ellipse(Point64(x, y), static_cast<double>(r), static_cast<double>(r), 70);
  if (Rnd(0, 1)) std::reverse(path.begin(), path.end());
  return path;
}

static void OptionOffsets(Output& out)
{
  engine.seed(7);
  for (int i = 0; i < 160; ++i)
  {
    const bool atLimit = i % 8 == 7, many = i % 20 == 3, callback = i % 5 == 4;
    const bool nonNegative = i % 3 == 1 && !atLimit, clamp = i % 16 == 15;
    const double size = atLimit ? std::ldexp(1.0, 57) : 1.0;
    const double delta = static_cast<double>(Rnd(-60, 120)) / 4 * size, arcTolerance = Rnd(0, 1) ? 0.5 * size : 0.0;
    out.Case(atLimit ? "limit" : many ? "many" : "nested");
    out.Put("delta", Text(delta));
    out.Put("miterLimit", "2");
    out.Put("arcTolerance", Text(arcTolerance));
    out.Put("preserveCollinear", "false");
    out.Put("reverseSolution", "false");
    out.Put("nonNegativeInput", nonNegative ? "true" : "false");
    out.Put("clampToRange", clamp ? "true" : "false");
    out.Put("callback", callback ? "true" : "false");
    ClipperOffset co(2, arcTolerance);
    co.NonNegativeInput(nonNegative);
    co.ClampToRange(clamp);
    if (callback)
      co.SetDeltaCallback([delta](const Path64& path, const PathD&, size_t curr, size_t prev)
        { return delta * (static_cast<double>(curr * 2 % path.size()) + static_cast<double>(prev % 2)) / 4; });
    const int64_t groups = Rnd(1, 3);
    for (int64_t k = 0; k < groups; ++k)
    {
      Paths64 paths(static_cast<size_t>(many ? Rnd(10, 30) : Rnd(1, 5)));
      for (auto& path : paths) path = atLimit ? families.back().path() : NestedPath();
      // only round polygons can have crossings with the option
      int join = nonNegative ? 2 : static_cast<int>(Rnd(0, 3));
      int end = nonNegative || Rnd(0, 3) ? 0 : static_cast<int>(Rnd(1, 4));
      // The last digit of a sine depends on the platform. That shows when an arc's radius is near 2^60.
      if (atLimit && join == 2) join = 1;
      if (atLimit && end == 4) end = 3;
      co.AddPaths(paths, static_cast<JoinType>(join), static_cast<EndType>(end));
      out.Put("group" + std::to_string(k), std::string(joinNames[join]) + " " + endNames[end] + " " + Text(paths));
    }
    Paths64 solution;
    PolyTree64 tree;
    co.Execute(delta, solution);
    out.Put("errorCode", std::to_string(co.ErrorCode()));
    co.Execute(delta, tree);
    out.Put("solution", Text(solution));
    out.Put("tree", Shorten(TreeText(tree)));
  }
}

static void Offsets(const std::string& dir)
{
  Output out(dir + "/offset.txt");
  engine.seed(2);
  const Path64 square = { Point64(0, 0), Point64(100, 0), Point64(100, 100), Point64(0, 100) };
  const Path64 hole = { Point64(30, 30), Point64(30, 70), Point64(70, 70), Point64(70, 30) };
  const Path64 concave = { Point64(0, 0), Point64(100, 0), Point64(100, 100), Point64(50, 20), Point64(0, 100) };
  const Path64 zigzag = { Point64(0, 0), Point64(50, 40), Point64(100, 0), Point64(100, 0), Point64(150, 5) };
  const Path64 line = { Point64(0, 0), Point64(100, 30) };
  const Path64 point = { Point64(7, 9) };
  const std::vector<std::pair<const char*, Paths64>> shapes = {
    { "square", { square } }, { "square with hole", { square, hole } },
    { "clockwise square with hole", { Path64(square.rbegin(), square.rend()), Path64(hole.rbegin(), hole.rend()) } },
    { "concave", { concave } }, { "zigzag", { zigzag } }, { "line", { line } }, { "point", { point } },
  };
  for (const auto& shape : shapes)
    for (int join = 0; join < 4; ++join)
      for (int end = 0; end < 5; ++end)
        for (const double delta : { 10.0, -10.0, 33.3 })
          PutOffset(out, std::string(shape.first) + " " + joinNames[join] + " " + endNames[end] + " " + Text(delta),
            { { shape.second, join, end } }, delta, join == 3 ? 3.0 : 2.0, end == 0 ? 0.25 : 2.0, end == 1, end == 2);
  // the default arc tolerance, several groups, random shapes and larger coordinates
  for (const double delta : { 0.0, 0.4, 5.0, 100.0 })
    PutOffset(out, "default arc tolerance " + Text(delta), { { { square, hole }, 2, 0 } }, delta, 2, 0, false, false);
  PutOffset(out, "groups", { { { square, hole }, 3, 0 }, { { zigzag }, 2, 4 }, { { point }, 0, 3 } }, 12, 2, 1, false,
    false);
  for (const auto& family : families)
  {
    const std::string name = family.name;
    if (name == "limit") continue;
    const double size = name == "medium" ? 1e4 : name == "large" ? 2e9 : name == "huge" ? 1e15 : name == "small" ? 1e2 : 10;
    for (int i = 0; i < 16; ++i)
    {
      const int join = i % 4, end = static_cast<int>(Rnd(0, 4));
      const double delta = static_cast<double>(Rnd(-20, 40)) / 100 * size;
      PutOffset(out, name + " " + joinNames[join] + " " + endNames[end] + " " + Text(delta),
        { { RandomPaths(family, 1, 3), join, end } }, delta, 2, size / 50, false, false);
    }
  }
  OptionOffsets(out);
}

static void RectClips(const std::string& dir)
{
  Output out(dir + "/rectclip.txt");
  engine.seed(3);
  for (const auto& family : families)
    for (int i = 0; i < 12; ++i)
    {
      const Paths64 paths = RandomPaths(family, 1, 4);
      Rect64 rect = GetBounds(paths);
      const int64_t w = rect.right - rect.left, h = rect.bottom - rect.top;
      rect = Rect64(rect.left + w / Rnd(3, 6), rect.top + h / Rnd(3, 6), rect.right - w / Rnd(3, 6),
        rect.bottom - h / Rnd(3, 6));
      out.Case(family.name);
      out.Put("rect", Text(rect));
      out.Put("paths", Text(paths));
      out.Put("solution", Text(RectClip(rect, paths)));
      out.Put("lines", Text(RectClipLines(rect, paths)));
    }
}

static void Minkowskis(const std::string& dir)
{
  Output out(dir + "/minkowski.txt");
  engine.seed(4);
  for (const auto& family : families)
  {
    if (std::string(family.name) == "limit") continue; // the sums are out of range
    for (int i = 0; i < 6; ++i)
    {
      const Path64 pattern = family.path(), path = family.path();
      const bool closed = i % 2 == 0;
      out.Case(family.name);
      out.Put("pattern", Text(pattern));
      out.Put("path", Text(path));
      out.Put("isClosed", closed ? "true" : "false");
      out.Put("sum", Text(MinkowskiSum(pattern, path, closed)));
      out.Put("diff", Text(MinkowskiDiff(pattern, path, closed)));
    }
  }
}

static void Helpers(const std::string& dir)
{
  Output out(dir + "/helpers.txt");
  engine.seed(5);
  for (const auto& family : families)
    for (int i = 0; i < 12; ++i)
    {
      Path64 path = family.path();
      if (i % 3 == 0) // some collinear points and duplicates
        for (size_t k = path.size() - 1; k > 0; k -= k > 1 ? 2 : 1)
          path.insert(path.begin() + static_cast<std::ptrdiff_t>(k), i % 2 ? path[k] : MidPoint(path[k - 1], path[k]));
      const Rect64 bounds = GetBounds(path);
      const double epsilon = static_cast<double>(bounds.bottom / 2 - bounds.top / 2) / static_cast<double>(Rnd(2, 20));
      out.Case(family.name);
      out.Put("path", Text(path));
      out.Put("epsilon", Text(epsilon));
      out.Put("area", Text(Area(path)));
      out.Put("bounds", Text(bounds));
      out.Put("simplifyClosed", Text(SimplifyPath(path, epsilon, true)));
      out.Put("simplifyOpen", Text(SimplifyPath(path, epsilon, false)));
      out.Put("ramerDouglasPeucker", Text(RamerDouglasPeucker(path, epsilon)));
      out.Put("trimClosed", Text(TrimCollinear(path, false)));
      out.Put("trimOpen", Text(TrimCollinear(path, true)));
      for (const bool closed : { true, false })
      {
        Path64 stripped = path;
        StripDuplicates(stripped, closed);
        out.Put(closed ? "stripClosed" : "stripOpen", Text(stripped));
      }
      Path64 points = { path[0], MidPoint(path[0], path[path.size() / 2]) };
      for (int k = 0; k < 6; ++k) points.emplace_back(Rnd(bounds.left, bounds.right), Rnd(bounds.top, bounds.bottom));
      std::string results;
      for (const auto& pt : points)
        results += std::string(results.empty() ? "" : " ") + pipNames[static_cast<int>(PointInPolygon(pt, path))];
      out.Put("points", Text(points));
      out.Put("pointInPolygon", results);
      const double rx = static_cast<double>(Rnd(1, 1000)), ry = static_cast<double>(Rnd(0, 1000));
      const size_t steps = static_cast<size_t>(i % 2 ? Rnd(3, 12) : 0);
      out.Put("ellipse", Text(rx) + " " + Text(ry) + " " + std::to_string(steps));
      out.Put("ellipseOut", Text(Ellipse(path[0], rx, ry, steps)));
    }
}

static PathsD ToPathsD(const Paths64& paths, double divisor)
{
  PathsD result;
  for (const auto& path : paths)
  {
    PathD p;
    for (const auto& pt : path) p.emplace_back(static_cast<double>(pt.x) / divisor, static_cast<double>(pt.y) / divisor);
    result.push_back(p);
  }
  return result;
}

static void Doubles(const std::string& dir)
{
  Output out(dir + "/double.txt");
  engine.seed(6);
  for (const int precision : { -1, 0, 2, 3, 6 })
    for (int ct = 1; ct <= 4; ++ct)
      for (int i = 0; i < 6; ++i)
      {
        const Family& family = families[i % 2 ? 4 : 1]; // medium and rects
        const double divisor = i % 2 ? 97 : 4;
        const PathsD subject = ToPathsD(RandomPaths(family, 1, 3), divisor),
          open = ToPathsD(RandomPaths(family, 0, 2), divisor), clip = ToPathsD(RandomPaths(family, 1, 2), divisor);
        const FillRule fr = static_cast<FillRule>(Rnd(0, 3));
        const double delta = static_cast<double>(Rnd(-9, 30)) / 8;
        out.Case(std::string(family.name) + " " + clipNames[ct] + " precision " + std::to_string(precision));
        out.Put("clipType", clipNames[ct]);
        out.Put("fillRule", fillNames[static_cast<int>(fr)]);
        out.Put("precision", std::to_string(precision));
        out.Put("subject", Text(subject));
        out.Put("open", Text(open));
        out.Put("clip", Text(clip));
        ClipperD c(precision);
        c.AddSubject(subject);
        c.AddOpenSubject(open);
        c.AddClip(clip);
        PathsD closedOut, openOut, treeOpenOut;
        PolyTreeD tree;
        if (!c.Execute(static_cast<ClipType>(ct), fr, closedOut, openOut) ||
          !c.Execute(static_cast<ClipType>(ct), fr, tree, treeOpenOut)) std::exit(5);
        out.Put("closedOut", Text(closedOut));
        out.Put("openOut", Text(openOut));
        out.Put("tree", TreeText(tree));
        out.Put("delta", Text(delta));
        out.Put("inflated", Text(InflatePaths(subject, delta, JoinType::Miter, EndType::Polygon, 2.0, precision)));
        const RectD bounds = GetBounds(subject);
        const RectD rect(bounds.left + bounds.Width() / 4, bounds.top + bounds.Height() / 4,
          bounds.right - bounds.Width() / 4, bounds.bottom - bounds.Height() / 4);
        out.Put("rect", Text(rect));
        out.Put("rectClip", Text(RectClip(rect, subject, precision)));
        out.Put("rectClipLines", Text(RectClipLines(rect, subject, precision)));
        out.Put("minkowskiSum", Text(MinkowskiSum(clip[0], subject[0], true, precision)));
        out.Put("minkowskiDiff", Text(MinkowskiDiff(clip[0], subject[0], true, precision)));
        out.Put("trimmed", Text(TrimCollinear(subject[0], precision, false)));
        out.Put("area", Text(Area(subject)));
      }
}

int main(int argc, char** argv)
{
  if (argc != 3) return 1;
  const std::string tests = argv[1], dir = argv[2];
  Booleans(dir);
  Files(tests, dir);
  Offsets(dir);
  RectClips(dir);
  Minkowskis(dir);
  Helpers(dir);
  Doubles(dir);
  return 0;
}
